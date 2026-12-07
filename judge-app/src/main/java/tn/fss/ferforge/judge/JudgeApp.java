package tn.fss.ferforge.judge;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;
import javafx.util.StringConverter;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.dto.TeamView;
import tn.fss.ferforge.common.presence.Heartbeat;
import tn.fss.ferforge.common.rmi.RmiTimeouts;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.ui.Look;
import tn.fss.ferforge.ui.Tone;

/**
 * The judge's window (design F5, F18). The form is built from the round's grid (F3). Pressing send
 * signs the evaluation and puts it in the outbox on this laptop (ADR 0014), which a background loop
 * sends; the window lists each evaluation of the round with its state, and warns in red while one
 * still waits near the close. The countdown comes from the server and runs on this laptop's
 * monotonic clock; the round is fetched again every 30 s, so an extension or a close shows up.
 */
public final class JudgeApp extends Application {

    private static final int REGISTRY_PORT = 1099;
    private static final String SENDING = "Saved on this laptop; sending it now";

    private final TextField host = new TextField(System.getenv().getOrDefault("FERFORGE_HOST", "localhost"));
    private final PasswordField code = new PasswordField();
    private final ComboBox<TeamView> team = new ComboBox<>();
    private final VBox formBox = new VBox(14);
    private final Label total = new Label();
    private final Label status = new Label();
    private final Label countdown = new Label();
    private final Label warning = new Label();
    private final Label formTitle = new Label("Evaluation");
    private final Label connectionChip = Look.chip("", Tone.IDLE);
    private final Label enrollmentChip = Look.chip("", Tone.IDLE);
    private final Label roundChip = Look.chip("", Tone.IDLE);
    private final VBox evaluations = new VBox(2);
    private final Label noEvaluations = new Label("No evaluation in this round yet");
    private ClientIdentity identity;
    private Outbox outbox;
    private volatile JudgeSession session;
    private String connectedHost = "";
    private EvaluationForm form;
    private RoundView round;

    @Override
    public void start(Stage stage) throws Exception {
        SerialFilters.installJvmFilter();
        RmiTimeouts.install(); // calls end after a time limit instead of waiting on a dead connection
        String profile = System.getenv().getOrDefault("FERFORGE_JUDGE_PROFILE", "judge");
        Path folder = Path.of(System.getProperty("user.home"), ".ferforge");
        identity = ClientIdentity.loadOrCreate(folder.resolve(profile + ".properties"));
        outbox = Outbox.open(folder.resolve(profile + "-outbox.json"));

        Button connect = new Button("Connect");
        Button enroll = new Button("Enroll");
        Button send = new Button("Sign and send");
        send.getStyleClass().add("accent");
        send.setTooltip(new Tooltip("Signs this evaluation, saves it on this laptop and sends it (Ctrl+Enter)"));
        code.setPromptText("one-time code from the organizer");
        connect.setOnAction(e -> connect());
        enroll.setOnAction(e -> {
            JudgeSession s = session;
            String typed = code.getText().trim();
            if (s == null) {
                status.setText("Connect first");
                return;
            }
            background(() -> {
                var result = s.client.enroll(typed);
                Platform.runLater(() -> {
                    status.setText(result.accepted() ? "Enrolled as " + result.judgeId() + " in space " + result.spaceId()
                            : "Refused: " + result.reason());
                    code.clear();
                    tick();
                });
            });
        });
        send.setOnAction(e -> sendEvaluation());
        team.setConverter(new StringConverter<>() {
            @Override
            public String toString(TeamView t) {
                return t == null ? "" : t.name() + (round == null ? "" : JudgeStatus.teamMark(outbox.latest(round.roundId(), t.id())));
            }

            @Override
            public TeamView fromString(String s) {
                return null;
            }
        });
        team.setMaxWidth(Double.MAX_VALUE);
        team.valueProperty().addListener((obs, old, now) -> formTitle.setText(now == null ? "Evaluation" : "Evaluation of " + now.name()));
        warning.getStyleClass().add("banner-bad");
        warning.setWrapText(true);
        warning.setMaxWidth(Double.MAX_VALUE);
        warning.managedProperty().bind(warning.textProperty().isNotEmpty());
        warning.visibleProperty().bind(warning.textProperty().isNotEmpty());
        countdown.getStyleClass().add("countdown");
        total.getStyleClass().add("total");
        status.getStyleClass().add("status-line");
        status.setWrapText(true);
        status.setMinHeight(Region.USE_PREF_SIZE);
        formTitle.getStyleClass().add("page-title");
        noEvaluations.getStyleClass().add("muted");
        evaluations.getStyleClass().add("evaluation-list");
        evaluations.getChildren().add(noEvaluations);
        for (Label l : new Label[] {connectionChip, enrollmentChip, roundChip}) {
            l.setMinWidth(Region.USE_PREF_SIZE);
        }

        Label title = new Label("Fer forgé");
        title.getStyleClass().add("page-title");
        Label role = new Label("Judge");
        role.getStyleClass().add("page-role");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Scene scene = new Scene(new VBox(), 1180, 760);
        boolean dark = Look.darkAtStart();
        HBox header = new HBox(10, title, role, spacer, Look.themeSwitch(scene, dark));
        header.setAlignment(Pos.CENTER_LEFT);

        HBox.setHgrow(host, Priority.ALWAYS);
        HBox.setHgrow(code, Priority.ALWAYS);
        HBox serverRow = new HBox(8, fieldLabel("Server"), host, connect);
        HBox codeRow = new HBox(8, fieldLabel("Enrollment code"), code, enroll);
        serverRow.setAlignment(Pos.CENTER_LEFT);
        codeRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(serverRow, Priority.ALWAYS);
        HBox.setHgrow(codeRow, Priority.ALWAYS);
        HBox steps = new HBox(24, serverRow, codeRow);
        Region chipSpacer = new Region();
        HBox.setHgrow(chipSpacer, Priority.ALWAYS);
        Label left = new Label("Time left");
        left.getStyleClass().addAll("muted", "small");
        HBox chips = new HBox(8, connectionChip, enrollmentChip, roundChip, chipSpacer, left, countdown);
        chips.setAlignment(Pos.CENTER_LEFT);
        VBox connection = new VBox(12, steps, chips);
        connection.getStyleClass().add("panel");

        Label teamLabel = new Label("Team");
        teamLabel.getStyleClass().add("section");
        Label listLabel = new Label("Your evaluations in this round");
        listLabel.getStyleClass().add("section");
        ScrollPane evaluationScroll = new ScrollPane(evaluations);
        evaluationScroll.setFitToWidth(true);
        evaluationScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(evaluationScroll, Priority.ALWAYS);
        VBox side = new VBox(8, teamLabel, team, listLabel, evaluationScroll);
        side.setPrefWidth(340);
        side.setMinWidth(300);
        side.setMaxWidth(380);

        formBox.getStyleClass().add("panel");
        Label emptyForm = new Label("Connect to the server to load this round's form.");
        emptyForm.getStyleClass().add("muted");
        formBox.getChildren().add(emptyForm);
        ScrollPane scroll = new ScrollPane(formBox);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        Region sendSpacer = new Region();
        HBox.setHgrow(sendSpacer, Priority.ALWAYS);
        HBox bottom = new HBox(16, total, sendSpacer, send);
        bottom.setAlignment(Pos.CENTER_LEFT);
        bottom.getStyleClass().add("panel");
        VBox main = new VBox(10, formTitle, warning, scroll, bottom);
        main.setMaxWidth(1100);
        HBox.setHgrow(main, Priority.ALWAYS);
        HBox body = new HBox(16, side, main);
        VBox.setVgrow(body, Priority.ALWAYS);

        VBox root = new VBox(12, header, connection, body, status);
        root.setPadding(new Insets(16));
        scene.setRoot(root);
        Look.install(scene, dark);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.ENTER, KeyCombination.CONTROL_DOWN), send::fire);

        repeat(Duration.seconds(1), this::tick);
        repeat(Duration.seconds(30), this::refreshRound);
        if (!outbox.problem().isEmpty()) {
            status.setText(outbox.problem());
        }
        tick();
        stage.setTitle("Fer forgé: judge");
        stage.setMinWidth(980);
        stage.setMinHeight(640);
        stage.setScene(scene);
        stage.show();
    }

    private static Label fieldLabel(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("field-label");
        label.setMinWidth(Region.USE_PREF_SIZE);
        return label;
    }

    private void connect() {
        String server = host.getText().trim();
        background(() -> {
            JudgeSession opened = JudgeSession.open(server, REGISTRY_PORT, Heartbeat.PORT, identity, outbox, () -> Platform.runLater(this::showOutbox));
            RoundView view = opened.client.refreshRound();
            Platform.runLater(() -> {
                if (session != null) {
                    session.close();
                }
                session = opened;
                connectedHost = server;
                showRound(view);
            });
        });
    }

    private void refreshRound() {
        JudgeSession s = session;
        if (s != null) {
            background(() -> {
                RoundView view = s.client.refreshRound();
                Platform.runLater(() -> showRound(view));
            });
        }
    }

    private void showRound(RoundView view) {
        boolean newRound = round == null || !round.roundId().equals(view.roundId());
        round = view;
        if (newRound) {
            team.getItems().setAll(view.teams());
            team.getSelectionModel().selectFirst();
        }
        if (view.grid() != null && (form == null || !form.grid().equals(view.grid()))) {
            buildForm(view.grid());
        }
        showOutbox();
    }

    private void showOutbox() {
        if (round == null) {
            return;
        }
        Map<String, String> names = round.teams().stream().collect(Collectors.toMap(TeamView::id, TeamView::name));
        List<JudgeStatus.Row> rows = JudgeStatus.rows(outbox.entries(), round.roundId(), names);
        evaluations.getChildren().setAll(rows.isEmpty() ? List.of(noEvaluations) : rows.stream().map(JudgeApp::evaluationCell).toList());
        if (SENDING.equals(status.getText())
                && outbox.entries().stream().noneMatch(e -> e.state() == Outbox.State.WAITING)) {
            status.setText(""); // answered: the list says what happened
        }
        TeamView selected = team.getValue();
        team.getItems().setAll(round.teams()); // redraws each team's mark
        team.setValue(selected);
        tick();
    }

    /** One evaluation: the team and its state on one line, the detail in plain dark text under them. */
    private static VBox evaluationCell(JudgeStatus.Row row) {
        Label name = new Label(row.team());
        name.getStyleClass().add("evaluation-team");
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        Label state = Look.chip(row.state(), row.tone());
        state.setMinWidth(Region.USE_PREF_SIZE);
        HBox top = new HBox(8, name, gap, state);
        top.setAlignment(Pos.CENTER_LEFT);
        Label detail = new Label(row.detail());
        detail.setWrapText(true);
        detail.setMinHeight(Region.USE_PREF_SIZE);
        detail.getStyleClass().add("evaluation-detail");
        VBox cell = new VBox(4, top, detail);
        cell.getStyleClass().add("evaluation-cell");
        return cell;
    }

    private void buildForm(Grid grid) {
        form = new EvaluationForm(grid);
        formBox.getChildren().setAll(new EvaluationFormView(form, this::updateTotal, this::advise).node());
        updateTotal();
    }

    /** The optional AI check of one comment (design F14 a), away from the screen thread. */
    private void advise(String criterionId, int markTenths, String comment, Consumer<String> show) {
        JudgeSession s = session;
        RoundView view = round;
        if (s == null || view == null) {
            show.accept("Connect first");
            return;
        }
        background(() -> {
            String text = s.advisor.advise(view.nonce(), criterionId, markTenths, comment);
            Platform.runLater(() -> show.accept(text));
        });
    }

    private void updateTotal() {
        int max = form.grid().criteriaMaxTenths() + form.grid().bonusMaxTenths();
        total.setText(String.format(Locale.ROOT, "Total: %.1f / %.1f", form.totalTenths() / 10.0, max / 10.0));
    }

    private void sendEvaluation() {
        JudgeSession s = session;
        if (s == null || form == null || team.getValue() == null) {
            status.setText("Connect first");
            return;
        }
        String missing = form.missingComment();
        if (missing != null) {
            status.setText("A comment is required for: " + form.grid().criterion(missing).orElseThrow().label());
            return;
        }
        String teamId = team.getValue().id();
        Map<String, Integer> marks = form.marks();
        Feedback words = form.words();
        background(() -> {
            SignedScore score = s.client.sign(teamId, marks, words);
            outbox.add(score, System.currentTimeMillis());
            s.wake();
            Platform.runLater(() -> {
                status.setText(SENDING);
                buildForm(form.grid()); // a fresh form for the next team
                showOutbox();
            });
        });
    }

    private void tick() {
        JudgeSession s = session;
        long left = s == null ? 0 : s.client.remainingMillis();
        boolean open = round != null && round.open() && left > 0;
        boolean hasRound = round != null && !round.roundId().isEmpty();
        countdown.setText(JudgeStatus.countdown(hasRound, open, left));
        Look.setTone(countdown, JudgeStatus.countdownTone(open, left));
        warning.setText(round == null ? "" : JudgeStatus.warning(outbox.entries(), round.roundId(), open, left,
                s == null ? "" : s.delivery.problem()));
        chip(connectionChip, JudgeStatus.connectionChip(s != null, connectedHost));
        chip(enrollmentChip, JudgeStatus.enrollmentChip(identity.id(), identity.spaceId()));
        chip(roundChip, JudgeStatus.roundChip(s != null && round != null, round == null ? "" : round.roundId(), open));
    }

    private static void chip(Label label, JudgeStatus.Chip chip) {
        Look.setChip(label, chip.text(), chip.tone());
    }

    private static void repeat(Duration every, Runnable action) {
        Timeline timeline = new Timeline(new KeyFrame(every, e -> action.run()));
        timeline.setCycleCount(Timeline.INDEFINITE);
        timeline.play();
    }

    private void background(ThrowingRunnable action) {
        Thread worker = new Thread(() -> {
            try {
                action.run();
            } catch (IllegalStateException ex) {
                Platform.runLater(() -> status.setText(ex.getMessage())); // a message meant for the judge
            } catch (Exception ex) {
                Platform.runLater(() -> status.setText("Error: " + ex.getClass().getSimpleName() + " " + ex.getMessage()));
            }
        }, "judge-network");
        worker.setDaemon(true);
        worker.start();
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @Override
    public void stop() {
        if (session != null) {
            session.close();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
