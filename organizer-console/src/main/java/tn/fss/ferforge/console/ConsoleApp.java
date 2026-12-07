package tn.fss.ferforge.console;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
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
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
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
 * The organizer's console (design F7, F17): who is here, what each judge still owes, and every
 * organizer task through forms, in four tabs: create the event (title, teams typed one per line, a
 * grid picked from a list), issue the codes, run the round, and read the results (fairness flags,
 * the ranking choice, the AI summary and the comment digests). Nobody types a command or a file. Every action is a command signed with the organizer's key,
 * as with the command-line tool (threat model T15, T42); codes go to a file the organizer chooses,
 * never to the screen (T16). The ranking arrives through JMS, reconnecting by itself; presence through a signed command every 2 s (T117). Calls to the
 * server run one at a time on a thread of their own, never on the screen thread, and look the
 * server up again after a failure ({@link ConsoleConnection}). With {@code FERFORGE_HOST} set, the
 * console connects at start, as the projector does.
 */
public final class ConsoleApp extends Application {

    private static final int REGISTRY_PORT = 1099;

    /** A team in a drop-down list: shown by name, sent by id. */
    record TeamItem(String id, String name) {
        @Override
        public String toString() {
            return name + " (" + id + ")";
        }
    }

    private final TextField host = new TextField(System.getenv().getOrDefault("FERFORGE_HOST", "localhost"));
    private final PasswordField bootstrapCode = new PasswordField();
    private final TextField eventTitle = new TextField();
    private final ComboBox<EventDraft.GridChoice> gridChoice = new ComboBox<>();
    private final TextArea teamList = new TextArea();
    private final TextArea reviewerList = new TextArea();
    private final TextField perTeam = new TextField("1");
    private final TextField validHours = new TextField("168");
    private final TextField revokeId = new TextField();
    private final TextField roundId = new TextField("R1");
    private final TextField roundLength = new TextField("7");
    private final ComboBox<String> lengthUnit = new ComboBox<>();
    private final TextField reviewersPerTeam = new TextField();
    private final TextField extraSeconds = new TextField("1");
    private final ComboBox<String> extraUnit = new ComboBox<>();
    private final TextField reason = new TextField();
    private final ComboBox<TeamItem> teamChoice = new ComboBox<>();
    private final ComboBox<TeamItem> digestTeam = new ComboBox<>();
    private final ComboBox<String> rankingKind = new ComboBox<>();
    private final TextField rankingReason = new TextField();
    private final TextField endReason = new TextField();
    private final TextField spaceTitle = new TextField();
    private final Label spaceLine = new Label();
    private final Label spaceList = hint("");
    private volatile String suggestedRound = "R1";
    private final TextArea output = new TextArea();
    private volatile Map<String, String> teams = Map.of();
    private volatile String reportHash = "";
    private volatile String reportJson = "";
    private volatile String digestHash = "";
    private volatile String digestTeamId = "";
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
    private final AtomicBoolean presencePending = new AtomicBoolean();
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
        eventTitle.setPromptText("for example: DAR peer review 2026");
        gridChoice.getItems().setAll(EventDraft.GRIDS);
        gridChoice.getSelectionModel().selectFirst();
        gridChoice.setMaxWidth(Double.MAX_VALUE);
        teamList.setPromptText("One team per line, for example:\nFer forgé\nDistributed chat\nRoom booking system");
        teamList.setPrefRowCount(8);
        reviewerList.setPromptText("One person per line: their id, then their own team.\nrev-01, Fer forgé\nrev-02, Distributed chat\nFor a jury, the id alone.");
        reviewerList.setPrefRowCount(8);
        revokeId.setPromptText("reviewer id");
        reason.setPromptText("reason (recorded)");
        reviewersPerTeam.setPromptText("optional");
        lengthUnit.getItems().setAll("minutes", "hours", "days");
        lengthUnit.setValue("days");
        extraUnit.getItems().setAll("minutes", "hours", "days");
        extraUnit.setValue("hours");
        rankingKind.getItems().setAll("raw", "adjusted");
        rankingKind.setValue("raw");
        rankingReason.setPromptText("why this ranking (recorded)");
        spaceTitle.setPromptText("for example: DAR class of 2026");
        endReason.setPromptText("why it ends (recorded), for example: peer review done");
        for (ComboBox<?> box : List.of(teamChoice, digestTeam, rankingKind)) {
            box.setMaxWidth(Double.MAX_VALUE);
        }
        teamChoice.setPromptText("pick a team");
        digestTeam.setPromptText("pick a team");
        output.setEditable(false);
        output.setWrapText(true);
        output.setPrefRowCount(14);
        output.setPromptText("Results appear here.");
        for (TextField field : List.of(host, bootstrapCode, eventTitle, revokeId, roundId, reason, rankingReason, endReason, spaceTitle)) {
            field.setMaxWidth(Double.MAX_VALUE);
            GridPane.setHgrow(field, Priority.ALWAYS);
        }
        for (TextField field : List.of(perTeam, validHours, roundLength, reviewersPerTeam, extraSeconds)) {
            field.setPrefColumnCount(5);
        }

        Button connectButton = button("Connect", this::connect);
        GridPane link = grid();
        link.addRow(0, label("Server"), host, connectButton);
        link.addRow(1, label("Bootstrap code"), bootstrapCode, button("Enroll", this::enroll));
        link.addRow(2, label("Space"), spaceLine);
        showSpace();
        Label updates = label("Live updates");
        HBox connectionHead = new HBox(8, sectionLabel("Connection"), new Region(), updates, footer);
        HBox.setHgrow(connectionHead.getChildren().get(1), Priority.ALWAYS);
        connectionHead.setAlignment(Pos.CENTER_LEFT);
        VBox connectionBox = new VBox(8, connectionHead, link);
        connectionBox.getStyleClass().add("panel");

        // 1. the event
        Button create = button("Create the event", this::createEvent);
        create.getStyleClass().add("accent");
        VBox eventTab = page(
                section("New event", new VBox(8, label("Title"), eventTitle, label("Grid"), gridChoice,
                        label("Teams, one per line"), teamList, hint("Each team gets an id: team-01, team-02... in this order. "
                                + "Every team starts on time; mark a late one in the Round tab. An event cannot be changed once created."),
                        create)),
                section("Finish this event", new VBox(8, endReason, button("Finish this event...", () -> endEvent(stage)),
                        hint("Close its round first. The event and all its evaluations stay in the record, which can still be "
                                + "audited; its codes stop working. Then create the next event above."))));

        // 2. the codes
        Button issue = button("Issue the codes to a file...", () -> issueCodes(stage));
        issue.getStyleClass().add("accent");
        GridPane fill = grid();
        fill.addRow(0, label("Reviewers per team"), perTeam, button("Fill the list", this::fillReviewers));
        GridPane valid = grid();
        valid.addRow(0, label("Codes valid for (hours)"), validHours);
        GridPane revoke = grid();
        revoke.addRow(0, label("Reviewer"), revokeId, button("Cancel the code", this::revokeCode));
        VBox codesTab = page(
                section("Who reviews", new VBox(8, fill, reviewerList, hint("Use a short id per person, never a name: the id is "
                        + "stored by the server. A person never reviews their own team."), valid, issue,
                        hint("The codes go into a file you choose and are never shown on screen. Give each person only their own line."))),
                section("Cancel an unused code", revoke));

        // 3. the round
        Button openButton = button("Open", this::openRound);
        openButton.getStyleClass().add("accent");
        Button closeButton = button("Close", () -> command("close-round", Map.of("roundId", roundId.getText().trim()), "round closed"));
        closeButton.getStyleClass().add("danger");
        GridPane roundBox = grid();
        roundBox.addRow(0, label("Round"), roundId);
        roundBox.addRow(1, label("Length"), roundLength, lengthUnit);
        roundBox.addRow(2, label("Reviewers per team"), reviewersPerTeam);
        HBox roundButtons = new HBox(8, openButton, closeButton);
        GridPane extendBox = grid();
        extendBox.addRow(0, label("Add"), extraSeconds, extraUnit, button("Extend", this::extendRound));
        extendBox.add(label("Reason"), 0, 1);
        extendBox.add(reason, 1, 1, 3, 1);
        HBox teamButtons = new HBox(8, button("Mark late", () -> setOnTime(false)), button("Mark on time", () -> setOnTime(true)));
        VBox roundTab = page(
                section("Round", new VBox(8, roundBox, hint("Reviewers per team: leave it empty and everyone reviews every other "
                        + "team; give a number and the server plans who reviews whom."), roundButtons)),
                section("Extend the open round", extendBox),
                section("Submitted on time", new VBox(8, teamChoice, teamButtons)));

        // 4. the results
        Button fairness = button("Run the fairness analysis", this::runFairness);
        fairness.getStyleClass().add("accent");
        GridPane choose = grid();
        choose.addRow(0, label("Ranking that counts"), rankingKind);
        choose.add(label("Reason"), 0, 1);
        choose.add(rankingReason, 1, 1);
        VBox resultsTab = page(
                section("Fairness", new VBox(8, new HBox(8, fairness, button("Save the report...", () -> saveReport(stage))),
                        hint("Flags are reasons to look, never verdicts. Nothing is changed."),
                        choose, button("Record this choice (after the close)", this::chooseRanking))),
                section("Reviews by reviewer", new VBox(8, new HBox(8, button("Show who reviewed whom", this::showReviews),
                        button("Save as CSV...", () -> saveReviews(stage))),
                        hint("Each reviewer, their own team, the teams they scored, the marks and the words: to grade a peer "
                                + "review or read a jury's work. Only you see this; teams never see who reviewed them."))),
                section("AI helpers", new VBox(8, button("Summary of the fairness results in plain words", this::summary),
                        label("Comments received by a team"), digestTeam,
                        new HBox(8, button("Draft the summary", this::draftDigest), button("Approve it for the team", this::approveDigest)),
                        hint("A person checks each sentence against the comment it cites before approving."))),
                hint("Results appear on the right, under the judges."));

        // 5. spaces: the server owner gives other organizers a space of their own (tenants)
        Button makeSpace = button("Create the space and save its organizer code...", () -> createSpace(stage));
        makeSpace.getStyleClass().add("accent");
        VBox spacesTab = page(
                section("New organizer space", new VBox(8, label("Title"), spaceTitle, makeSpace,
                        hint("Only the server owner's console (the main space) can do this. The new organizer gets an empty "
                                + "space of their own: their events, codes, judges and results, which no other organizer sees. "
                                + "The code goes into a file you choose and is never shown on screen; send it to that organizer "
                                + "with the server's Tailscale share link."))),
                section("Spaces on this server", spaceList));

        TabPane tasks = new TabPane(tab("1. Event", eventTab), tab("2. Codes", codesTab), tab("3. Round", roundTab),
                tab("4. Results", resultsTab), tab("5. Spaces", spacesTab));
        VBox.setVgrow(tasks, Priority.ALWAYS);
        VBox controls = new VBox(12, connectionBox, tasks);
        controls.setPrefWidth(520);
        controls.setMinWidth(470);
        controls.setMaxWidth(560);
        VBox controlScroll = controls;

        VBox statePanel = new VBox(header);
        statePanel.getStyleClass().add("panel");
        Label judgesLabel = new Label("Judges");
        judgesLabel.getStyleClass().add("section");
        output.managedProperty().bind(output.textProperty().isNotEmpty());
        output.visibleProperty().bind(output.textProperty().isNotEmpty());
        output.setPrefHeight(260);
        output.setMinHeight(Region.USE_PREF_SIZE);
        VBox right = new VBox(8, statePanel, judgesLabel, judges, output, refused, status);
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
        // who is here, every 2 s, through a signed command: it is this organizer's alone (threat model T117)
        Timeline here = new Timeline(new KeyFrame(Duration.seconds(2), e -> askPresence()));
        here.setCycleCount(Timeline.INDEFINITE);
        here.play();
        stage.setTitle("Fer forgé: organizer console");
        stage.setMinWidth(980);
        stage.setMinHeight(640);
        stage.setScene(scene);
        stage.show();
        if (System.getenv("FERFORGE_HOST") != null) {
            connect();
        }
    }

    /** One presence question at a time, on its own thread, so a slow server never queues them up. */
    private void askPresence() {
        ConsoleConnection link = connection;
        if (link == null || !presencePending.compareAndSet(false, true)) {
            return;
        }
        Thread ask = new Thread(() -> {
            try {
                CommandResult result = link.send("presence", Map.of());
                if (result.ok() && result.data().containsKey("presence")) {
                    presence = PresenceEvent.fromJson(result.data().get("presence"));
                    Platform.runLater(this::redraw);
                }
            } catch (Exception e) {
                // the next question, 2 s later, tries again; the connection chip already says the server is away
            } finally {
                presencePending.set(false);
            }
        }, "console-presence");
        ask.setDaemon(true);
        ask.start();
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
            feeds = ConsoleFeeds.open(server, identity.spaceId(), this::refresh, watcher());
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
            Platform.runLater(() -> {
                status.setText(result.accepted() ? "Enrolled as the organizer of space " + result.spaceId() : "Refused: " + result.reason());
                showSpace();
            });
            if (result.accepted()) {
                openFeeds(host.getText().trim()); // the live feeds of the space this code opened
                refresh();
            }
        });
    }

    private void showSpace() {
        String space = identity.spaceId();
        spaceLine.setText(space.equals(tn.fss.ferforge.common.space.SpaceIds.MAIN) ? "main (the server owner's space)" : space);
    }

    /** The server owner creates a space; its one-time organizer code goes to a file only (like the judges' codes). */
    private void createSpace(Stage stage) {
        String title = spaceTitle.getText().trim();
        String spaceId;
        try {
            spaceId = EventDraft.spaceId(title);
        } catch (IllegalArgumentException e) {
            status.setText(e.getMessage());
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("organizer-" + spaceId + ".txt");
        File file = chooser.showSaveDialog(stage);
        ConsoleConnection link = connected();
        if (file == null || link == null) {
            return;
        }
        String server = host.getText().trim();
        background(() -> {
            CommandResult result = link.send("create-space", Map.of("spaceId", spaceId, "title", title));
            String message;
            if (result.ok()) {
                try {
                    java.nio.file.Files.writeString(file.toPath(),
                            EventDraft.organizerSheet(spaceId, title, result.data().get("organizerCode"), server));
                    message = "Space " + spaceId + " created; its organizer code is in " + file.getName() + " (works once)";
                } catch (java.io.IOException e) {
                    message = "Space " + spaceId + " created, but the file could not be written: " + e.getMessage();
                }
            } else {
                message = "Refused: " + result.message();
            }
            String shown = message;
            Platform.runLater(() -> {
                status.setText(shown);
                spaceTitle.clear();
            });
            refresh();
        });
    }

    private void createEvent() {
        Map<String, Object> args;
        try {
            args = EventDraft.createEvent(eventTitle.getText(), teamList.getText(), EventDraft.grid(gridChoice.getValue()));
        } catch (Exception e) {
            status.setText(e.getMessage());
            return;
        }
        command("create-event", args, "event created; now issue the codes (tab 2)");
    }

    private void endEvent(Stage stage) {
        String why = endReason.getText().trim();
        if (why.isEmpty()) {
            status.setText("Type why the event ends; the reason is recorded");
            return;
        }
        javafx.scene.control.Alert ask = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.CONFIRMATION,
                "The current event will be finished. Its record stays and can still be audited, but its codes stop "
                        + "working and its teams can no longer read their comments here. This cannot be undone.",
                javafx.scene.control.ButtonType.CANCEL, javafx.scene.control.ButtonType.OK);
        ask.initOwner(stage);
        ask.setHeaderText("Finish this event?");
        if (ask.showAndWait().filter(javafx.scene.control.ButtonType.OK::equals).isEmpty()) {
            return;
        }
        endReason.clear();
        command("end-event", Map.of("reason", why), "event finished; create the next one in tab 1");
    }

    private void fillReviewers() {
        try {
            reviewerList.setText(EventDraft.reviewerLines(teams, Integer.parseInt(perTeam.getText().trim())));
        } catch (NumberFormatException e) {
            status.setText("Type the reviewers per team as a whole number");
        } catch (IllegalArgumentException e) {
            status.setText(teams.isEmpty() ? "Create the event first, then connect again" : e.getMessage());
        }
    }

    /** Issues every code of the list in one command, into a file the organizer chooses; codes are never shown (T16). */
    private void issueCodes(Stage stage) {
        List<EventDraft.Reviewer> reviewers;
        Map<String, Object> args;
        try {
            reviewers = EventDraft.reviewers(reviewerList.getText(), teams);
            args = EventDraft.issueCodes(reviewers, Integer.parseInt(validHours.getText().trim()));
        } catch (NumberFormatException e) {
            status.setText("Type the hours as a whole number");
            return;
        } catch (IllegalArgumentException e) {
            status.setText(e.getMessage());
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("codes.csv");
        File file = chooser.showSaveDialog(stage);
        ConsoleConnection link = connected();
        if (file == null || link == null) {
            return;
        }
        Map<String, String> ownTeams = new LinkedHashMap<>();
        reviewers.forEach(r -> ownTeams.put(r.id(), r.ownTeam()));
        background(() -> {
            CommandResult result = link.send("issue-codes", args);
            if (result.ok()) {
                CodesFile.write(file.toPath(), ownTeams, result.data());
            }
            Platform.runLater(() -> status.setText(result.ok() ? reviewers.size() + " codes written to " + file.getName()
                    + "; give each person only their own line" : "Refused: " + result.message()));
            refresh();
        });
    }

    private void revokeCode() {
        command("revoke-code", Map.of("judgeId", EventDraft.id(revokeId.getText())), "code cancelled");
    }

    private void openRound() {
        String id = roundId.getText().trim();
        Map<String, Object> args = new LinkedHashMap<>();
        try {
            args.put("roundId", id);
            args.put("durationSeconds", EventDraft.seconds(roundLength.getText(), lengthUnit.getValue()));
            if (!reviewersPerTeam.getText().isBlank()) {
                args.put("reviewersPerTeam", Integer.parseInt(reviewersPerTeam.getText().trim()));
            }
        } catch (NumberFormatException e) {
            status.setText("Type the reviewers per team as a whole number, or leave it empty");
            return;
        } catch (IllegalArgumentException e) {
            status.setText(e.getMessage());
            return;
        }
        command("open-round", args, "round " + id + " open");
    }

    private void extendRound() {
        try {
            command("extend-round", Map.of("roundId", roundId.getText().trim(),
                    "extraSeconds", EventDraft.seconds(extraSeconds.getText(), extraUnit.getValue()), "reason", reason.getText().trim()),
                    "round extended");
        } catch (IllegalArgumentException e) {
            status.setText(e.getMessage());
        }
    }

    private void setOnTime(boolean onTime) {
        TeamItem team = teamChoice.getValue();
        if (team == null) {
            status.setText("Pick a team first");
            return;
        }
        command("set-on-time", Map.of("teamId", team.id(), "onTime", onTime), team.name() + (onTime ? " is on time" : " is late"));
    }

    private void runFairness() {
        ConsoleConnection link = connected();
        if (link == null) {
            return;
        }
        String round = roundId.getText().trim();
        output.setText("The analysis is running through CORBA; this can take a minute...");
        background(() -> {
            CommandResult result = untilReady(link, "fairness", Map.of("roundId", round));
            if (result.ok() && result.data().containsKey("reportHash")) {
                reportHash = result.data().get("reportHash");
                reportJson = result.data().getOrDefault("report", "");
            }
            Platform.runLater(() -> output.setText(ConsoleModel.fairnessText(result)));
        });
    }

    private void saveReport(Stage stage) {
        if (reportJson.isEmpty()) {
            status.setText("Run the fairness analysis first");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("fairness-" + roundId.getText().trim() + ".json");
        File file = chooser.showSaveDialog(stage);
        if (file == null) {
            return;
        }
        try {
            Files.writeString(file.toPath(), reportJson, StandardCharsets.UTF_8); // exactly as its fingerprint covers it
            status.setText("Report saved to " + file.getName());
        } catch (Exception e) {
            status.setText("Could not save: " + e.getMessage());
        }
    }

    private void chooseRanking() {
        if (reportHash.isEmpty()) {
            status.setText("Run the fairness analysis first: the choice cites its report");
            return;
        }
        command("choose-ranking", Map.of("roundId", roundId.getText().trim(), "ranking", rankingKind.getValue(),
                "reportHash", reportHash, "reason", rankingReason.getText().trim()), "the " + rankingKind.getValue() + " ranking counts");
    }

    private void showReviews() {
        ConsoleConnection link = connected();
        if (link == null) {
            return;
        }
        background(() -> {
            CommandResult result = link.send("reviews", Map.of());
            Platform.runLater(() -> output.setText(Reviews.text(result)));
        });
    }

    private void saveReviews(Stage stage) {
        ConsoleConnection link = connected();
        if (link == null) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("reviews.csv");
        File file = chooser.showSaveDialog(stage);
        if (file == null) {
            return;
        }
        background(() -> {
            CommandResult result = link.send("reviews", Map.of());
            String message;
            if (!result.ok()) {
                message = "Refused: " + result.message();
            } else {
                try {
                    java.nio.file.Files.writeString(file.toPath(), Reviews.csv(result));
                    message = result.message() + " saved to " + file.getName();
                } catch (java.io.IOException e) {
                    message = "The file could not be written: " + e.getMessage();
                }
            }
            String shown = message;
            Platform.runLater(() -> status.setText(shown));
        });
    }

    private void summary() {
        ConsoleConnection link = connected();
        if (link == null) {
            return;
        }
        String round = roundId.getText().trim();
        output.setText("The AI is writing the summary...");
        background(() -> {
            CommandResult result = untilReady(link, "summary", Map.of("roundId", round));
            Platform.runLater(() -> output.setText(ConsoleModel.summaryText(result)));
        });
    }

    private void draftDigest() {
        ConsoleConnection link = connected();
        TeamItem team = digestTeam.getValue();
        if (link == null) {
            return;
        }
        if (team == null) {
            status.setText("Pick a team first");
            return;
        }
        String round = roundId.getText().trim();
        output.setText("The AI is drafting the summary of the comments " + team.name() + " received...");
        background(() -> {
            CommandResult result = untilReady(link, "digest", Map.of("roundId", round, "teamId", team.id()));
            if (result.ok() && result.data().containsKey("digestHash")) {
                digestHash = result.data().get("digestHash");
                digestTeamId = team.id();
            }
            Platform.runLater(() -> output.setText(ConsoleModel.digestText(result)));
        });
    }

    private void approveDigest() {
        TeamItem team = digestTeam.getValue();
        if (team == null || digestHash.isEmpty() || !team.id().equals(digestTeamId)) {
            status.setText("Draft this team's summary and read it first");
            return;
        }
        command("approve-digest", Map.of("roundId", roundId.getText().trim(), "teamId", team.id(), "digestHash", digestHash),
                "approved: " + team.name() + " can now read it on the page");
    }

    /** Sends a slow command again while the server answers "working", up to about three minutes. */
    private CommandResult untilReady(ConsoleConnection link, String name, Map<String, Object> args) throws Exception {
        CommandResult result = link.send(name, args);
        for (int i = 0; i < 90 && result.ok() && "working".equals(result.data().get("state")); i++) {
            Thread.sleep(2_000);
            result = link.send(name, args);
        }
        return result;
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
                showTeams(statusResult.ok() ? ConsoleModel.teams(statusResult.data()) : Map.of());
                String current = statusResult.data().getOrDefault("round", "");
                StringBuilder spaces = new StringBuilder();
                statusResult.data().forEach((key, value) -> {
                    if (key.startsWith("space:")) {
                        spaces.append(key.substring(6)).append(": ").append(value).append('\n');
                    }
                });
                spaceList.setText(spaces.length() == 0 ? "None yet." : spaces.toString().strip());
                String next = statusResult.data().getOrDefault("nextRoundId", "");
                if (current.isEmpty() && !next.isEmpty() && !roundId.isFocused()
                        && (roundId.getText().isBlank() || roundId.getText().trim().equals(suggestedRound))) {
                    roundId.setText(next); // the event has no round yet: suggest the first id the record has not used
                    suggestedRound = next;
                }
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

    private void showTeams(Map<String, String> now) {
        if (now.equals(teams)) {
            return;
        }
        teams = now;
        List<TeamItem> items = now.entrySet().stream().map(e -> new TeamItem(e.getKey(), e.getValue())).toList();
        for (ComboBox<TeamItem> box : List.of(teamChoice, digestTeam)) {
            TeamItem chosen = box.getValue();
            box.getItems().setAll(items);
            if (chosen != null && items.contains(chosen)) {
                box.setValue(chosen);
            }
        }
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

    private static Label hint(String text) {
        Label hint = new Label(text);
        hint.getStyleClass().add("hint");
        hint.setWrapText(true);
        hint.setMinHeight(Region.USE_PREF_SIZE);
        return hint;
    }

    private static VBox page(Node... parts) {
        VBox page = new VBox(12, parts);
        page.setPadding(new Insets(12, 4, 12, 0));
        return page;
    }

    private static Tab tab(String title, VBox page) {
        ScrollPane scroll = new ScrollPane(page);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        Tab tab = new Tab(title, scroll);
        tab.setClosable(false);
        return tab;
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
