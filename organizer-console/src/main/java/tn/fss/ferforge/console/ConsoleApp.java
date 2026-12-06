package tn.fss.ferforge.console;

import java.io.File;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.rmi.RmiTimeouts;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.PresenceEvent;
import tn.fss.ferforge.organizer.CodesFile;
import tn.fss.ferforge.organizer.OrganizerClient;
import tn.fss.ferforge.ui.Look;
import tn.fss.ferforge.ui.Tone;

/**
 * The organizer's console (design F7, F17): who is here, what each judge still owes, the event and
 * the round, and the round's controls. Every action is a command signed with the organizer's key,
 * as with the command-line tool (threat model T15, T42); codes go to a file the organizer chooses,
 * never to the screen (T16). Presence arrives through JMS, reconnecting by itself. Calls to the
 * server run one at a time on a thread of their own, never on the screen thread, and look the
 * server up again after a failure ({@link ConsoleConnection}). With {@code FERFORGE_HOST} set, the
 * console connects at start, as the projector does.
 */
public final class ConsoleApp extends Application {

    private static final int REGISTRY_PORT = 1099;

    private final TextField host = new TextField(System.getenv().getOrDefault("FERFORGE_HOST", "localhost"));
    private final PasswordField bootstrapCode = new PasswordField();
    private final TextField roundId = new TextField("R1");
    private final TextField minutes = new TextField("60");
    private final TextField extraSeconds = new TextField("120");
    private final TextField reason = new TextField();
    private final TextField judgeId = new TextField();
    private final TextField ownTeam = new TextField();
    private final TextField teamId = new TextField();
    private final Label header = new Label("Not connected");
    private final TableView<ConsoleModel.JudgeLine> judges = new TableView<>();
    private final Label refused = new Label();
    private final Label status = new Label();
    private final Label footer = Look.chip(ConsoleModel.connection(false, null), Tone.WARN);
    private ClientIdentity identity;
    private volatile ConsoleConnection connection;
    private final ExecutorService network = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "console-network");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean refreshPending = new AtomicBoolean();
    private volatile boolean roundFieldFilled;
    private volatile ConsoleFeeds feeds;
    private volatile PresenceEvent presence = new PresenceEvent(List.of(), Map.of());
    private volatile Map<String, String> progress = Map.of();
    private LocalTime disconnectedSince;

    @Override
    public void start(Stage stage) throws Exception {
        SerialFilters.installJvmFilter();
        RmiTimeouts.install(); // calls end after a time limit instead of waiting on a dead connection
        identity = ClientIdentity.loadOrCreate(Path.of(System.getProperty("user.home"), ".ferforge",
                System.getenv().getOrDefault("FERFORGE_ORGANIZER_PROFILE", "organizer") + ".properties"));

        header.getStyleClass().add("total");
        for (Label line : List.of(header, refused, status)) {
            line.setWrapText(true);
            line.setMinHeight(Region.USE_PREF_SIZE); // otherwise the box keeps one line and cuts the text
        }
        refused.getStyleClass().add("banner-note");
        refused.setMaxWidth(Double.MAX_VALUE);
        refused.managedProperty().bind(refused.textProperty().isNotEmpty());
        refused.visibleProperty().bind(refused.textProperty().isNotEmpty());
        status.getStyleClass().add("status-line");
        judges.getColumns().add(column("Judge", ConsoleModel.JudgeLine::judgeId, 160));
        TableColumn<ConsoleModel.JudgeLine, String> presenceColumn = column("Presence", ConsoleModel.JudgeLine::presence, 280);
        presenceColumn.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                getStyleClass().removeIf(c -> c.startsWith("tone-"));
                setText(empty ? null : text);
                if (!empty && text != null) {
                    getStyleClass().add(ConsoleModel.presenceTone(text).styleClass());
                }
            }
        });
        judges.getColumns().add(presenceColumn);
        judges.getColumns().add(column("Evaluations (done/owed)", ConsoleModel.JudgeLine::progress, 200));
        judges.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        judges.setPlaceholder(new Label("No judge enrolled yet"));
        VBox.setVgrow(judges, Priority.ALWAYS);
        bootstrapCode.setPromptText("bootstrap code, first time only");
        reason.setPromptText("reason (recorded)");
        judgeId.setPromptText("judge id");
        ownTeam.setPromptText("own team (peers)");
        teamId.setPromptText("team id");
        for (TextField field : List.of(host, bootstrapCode, roundId, minutes, extraSeconds, reason, judgeId, ownTeam, teamId)) {
            field.setMaxWidth(Double.MAX_VALUE);
            GridPane.setHgrow(field, Priority.ALWAYS);
        }
        minutes.setPrefColumnCount(5);
        extraSeconds.setPrefColumnCount(5);

        Button connectButton = button("Connect", this::connect);
        Button openButton = button("Open", this::openRound);
        openButton.getStyleClass().add("accent");
        Button closeButton = button("Close", () -> command("close-round", Map.of("roundId", roundId.getText().trim()), "round closed"));
        closeButton.getStyleClass().add("danger");
        Button issueButton = button("Issue to a file...", () -> issueCode(stage));
        issueButton.setTooltip(new Tooltip("The code goes into a file you choose and is never shown on screen. Give it to the judge only."));

        GridPane link = grid();
        link.addRow(0, label("Server"), host, connectButton);
        link.addRow(1, label("Bootstrap code"), bootstrapCode, button("Enroll", this::enroll));
        GridPane roundBox = grid();
        roundBox.addRow(0, label("Round"), roundId, openButton, closeButton);
        roundBox.addRow(1, label("Minutes"), minutes);
        roundBox.addRow(2, label("Extend by (s)"), extraSeconds, button("Extend", this::extendRound));
        roundBox.add(reason, 1, 3, 3, 1);
        roundBox.add(label("Reason"), 0, 3);
        GridPane teamBox = grid();
        teamBox.addRow(0, label("Team"), teamId, button("Mark late", () -> setOnTime(false)),
                button("Mark on time", () -> setOnTime(true)));
        GridPane codeBox = grid();
        codeBox.addRow(0, label("Judge id"), judgeId);
        codeBox.addRow(1, label("Own team"), ownTeam, issueButton);

        Label updates = label("Live updates");
        HBox connectionHead = new HBox(8, sectionLabel("Connection"), new Region(), updates, footer);
        HBox.setHgrow(connectionHead.getChildren().get(1), Priority.ALWAYS);
        connectionHead.setAlignment(Pos.CENTER_LEFT);
        VBox connectionBox = new VBox(8, connectionHead, link);
        connectionBox.getStyleClass().add("panel");
        VBox controls = new VBox(12, connectionBox, section("Round", roundBox), section("Team", teamBox),
                section("New judge code", codeBox));
        controls.setPrefWidth(430);
        controls.setMinWidth(400);
        controls.setMaxWidth(470);
        ScrollPane controlScroll = new ScrollPane(controls);
        controlScroll.setFitToWidth(true);
        controlScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        controlScroll.setPrefWidth(450);
        controlScroll.setMinWidth(420);
        controlScroll.setMaxWidth(490);

        VBox statePanel = new VBox(header);
        statePanel.getStyleClass().add("panel");
        Label judgesLabel = new Label("Judges");
        judgesLabel.getStyleClass().add("section");
        VBox right = new VBox(8, statePanel, judgesLabel, judges, refused, status);
        HBox.setHgrow(right, Priority.ALWAYS);
        HBox body = new HBox(16, controlScroll, right);
        VBox.setVgrow(body, Priority.ALWAYS);

        Label title = new Label("Fer forgé");
        title.getStyleClass().add("page-title");
        Label role = new Label("Organizer console");
        role.getStyleClass().add("page-role");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Scene scene = new Scene(new VBox(), 1180, 760);
        boolean dark = Look.darkAtStart();
        HBox top = new HBox(10, title, role, spacer, Look.themeSwitch(scene, dark));
        top.setAlignment(Pos.CENTER_LEFT);
        VBox root = new VBox(12, top, body);
        root.setPadding(new Insets(16));
        scene.setRoot(root);
        Look.install(scene, dark);

        Timeline refresh = new Timeline(new KeyFrame(Duration.seconds(10), e -> refresh()));
        refresh.setCycleCount(Timeline.INDEFINITE);
        refresh.play();
        stage.setTitle("Fer forgé: organizer console");
        stage.setMinWidth(980);
        stage.setMinHeight(640);
        stage.setScene(scene);
        stage.show();
        if (System.getenv("FERFORGE_HOST") != null) {
            connect();
        }
    }

    private void connect() {
        String server = host.getText().trim();
        connection = new ConsoleConnection(() -> OrganizerClient.connect(server, REGISTRY_PORT, identity));
        roundFieldFilled = false;
        refresh();
        Thread feeds = new Thread(() -> openFeeds(server), "console-feeds");
        feeds.setDaemon(true);
        feeds.start();
    }

    /**
     * Presence and the ranking, on a thread of their own, so a broker that is down never holds up the
     * commands; one opening at a time.
     */
    private synchronized void openFeeds(String server) {
        try {
            closeFeeds();
            feeds = ConsoleFeeds.open(server, event -> {
                presence = event;
                Platform.runLater(this::redraw);
            }, this::refresh, watcher());
            Platform.runLater(() -> {
                disconnectedSince = null;
                live(ConsoleModel.connection(true, null));
            });
        } catch (Exception e) {
            Platform.runLater(() -> status.setText("Live feed not open: " + e.getMessage()));
        }
    }

    private EventSubscriber.ConnectionWatcher watcher() {
        return new EventSubscriber.ConnectionWatcher() {
            @Override
            public void interrupted() {
                Platform.runLater(() -> {
                    disconnectedSince = LocalTime.now();
                    live(ConsoleModel.connection(false, disconnectedSince));
                });
            }

            @Override
            public void resumed() {
                Platform.runLater(() -> live(ConsoleModel.connection(true, null)));
            }
        };
    }

    private void enroll() {
        String code = bootstrapCode.getText().trim();
        bootstrapCode.clear();
        ConsoleConnection link = connected();
        if (link == null) {
            return;
        }
        background(() -> {
            var result = link.enroll(code);
            Platform.runLater(() -> status.setText(result.accepted() ? "Enrolled as the organizer" : "Refused: " + result.reason()));
        });
    }

    private void openRound() {
        String id = roundId.getText().trim();
        Integer length = number(minutes, "minutes");
        if (length != null) {
            command("open-round", Map.of("roundId", id, "durationSeconds", length * 60), "round " + id + " open");
        }
    }

    private void extendRound() {
        Integer extra = number(extraSeconds, "seconds");
        if (extra != null) {
            command("extend-round", Map.of("roundId", roundId.getText().trim(), "extraSeconds", extra, "reason", reason.getText().trim()),
                    "round extended");
        }
    }

    /** A whole number from a field, or null after saying what is wrong. */
    private Integer number(TextField field, String what) {
        try {
            return Integer.parseInt(field.getText().trim());
        } catch (NumberFormatException e) {
            status.setText("Type the " + what + " as a whole number");
            return null;
        }
    }

    private void setOnTime(boolean onTime) {
        command("set-on-time", Map.of("teamId", teamId.getText().trim(), "onTime", onTime), "team updated");
    }

    /** Issues one code and adds it to a codes file the organizer chooses; the code is never shown (T16). */
    private void issueCode(Stage stage) {
        String id = judgeId.getText().trim();
        String team = ownTeam.getText().trim();
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("codes.csv");
        File file = chooser.showSaveDialog(stage);
        if (file == null) {
            return;
        }
        Map<String, Object> judge = new HashMap<>(Map.of("judgeId", id));
        if (!team.isEmpty()) {
            judge.put("ownTeam", team);
        }
        ConsoleConnection link = connected();
        if (link == null) {
            return;
        }
        background(() -> {
            CommandResult result = link.send("issue-codes", Map.of("judges", List.of(judge)));
            if (result.ok()) {
                CodesFile.write(file.toPath(), Map.of(id, team), result.data());
            }
            Platform.runLater(() -> status.setText(result.ok() ? "Code of " + id + " added to " + file.getName() + "; give it to the judge only"
                    : "Refused: " + result.message()));
            refresh();
        });
    }

    private void command(String name, Map<String, Object> args, String done) {
        ConsoleConnection link = connected();
        if (link == null) {
            return;
        }
        background(() -> {
            CommandResult result = link.send(name, args);
            Platform.runLater(() -> status.setText(result.ok() ? done : "Refused: " + result.message()));
            refresh();
        });
    }

    /** The connection, or null after asking the organizer to connect first. */
    private ConsoleConnection connected() {
        ConsoleConnection link = connection;
        if (link == null) {
            status.setText("Connect to the server first");
        }
        return link;
    }

    /** Status and progress through signed commands, then the screen; at most one refresh waits at a time. */
    private void refresh() {
        ConsoleConnection link = connection;
        if (link == null || !refreshPending.compareAndSet(false, true)) {
            return;
        }
        background(() -> {
            refreshPending.set(false);
            CommandResult statusResult = link.send("status", Map.of());
            progress = link.send("progress", Map.of()).data();
            Platform.runLater(() -> {
                header.setText(ConsoleModel.header(statusResult));
                String current = statusResult.data().getOrDefault("round", "");
                if (!roundFieldFilled && !current.isEmpty()) {
                    roundId.setText(current); // once after connecting; later the organizer's own text stays
                    roundFieldFilled = true;
                }
                if (ConsoleModel.isConnectionProblem(status.getText())) {
                    status.setText(""); // the server answers again
                }
                redraw();
            });
        });
    }

    private void redraw() {
        judges.getItems().setAll(ConsoleModel.lines(presence, progress));
        refused.setText(ConsoleModel.refused(presence.dropped()));
    }

    private void live(String shown) {
        Look.setChip(footer, shown, ConsoleModel.connectionTone(shown));
    }

    private static GridPane grid() {
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(8);
        return grid;
    }

    private static Label label(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("field-label");
        label.setMinWidth(Region.USE_PREF_SIZE);
        return label;
    }

    private static Label sectionLabel(String title) {
        Label heading = new Label(title);
        heading.getStyleClass().add("section");
        return heading;
    }

    private static VBox section(String title, Node content) {
        VBox box = new VBox(8, sectionLabel(title), content);
        box.getStyleClass().add("panel");
        return box;
    }

    private static Button button(String text, Runnable action) {
        Button button = new Button(text);
        button.setMinWidth(Region.USE_PREF_SIZE); // never cut a label to "Clo..."
        button.setOnAction(e -> action.run());
        return button;
    }

    private static TableColumn<ConsoleModel.JudgeLine, String> column(String title,
            java.util.function.Function<ConsoleModel.JudgeLine, String> value, double width) {
        TableColumn<ConsoleModel.JudgeLine, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new SimpleStringProperty(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        column.setSortable(false);
        return column;
    }

    /** Runs a call to the server on the network thread, after the ones already waiting. */
    private void background(ThrowingRunnable action) {
        network.execute(() -> {
            try {
                action.run();
            } catch (Exception ex) {
                Platform.runLater(() -> status.setText(ConsoleModel.problem(ex)));
            }
        });
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    /** Closes the current feeds without waiting for an opening in progress (as the projector does). */
    private void closeFeeds() throws Exception {
        ConsoleFeeds current = feeds;
        feeds = null;
        if (current != null) {
            current.close();
        }
    }

    @Override
    public void stop() throws Exception {
        network.shutdownNow();
        closeFeeds();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
