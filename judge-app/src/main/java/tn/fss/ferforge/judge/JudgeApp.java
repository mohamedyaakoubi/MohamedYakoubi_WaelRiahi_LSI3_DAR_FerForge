package tn.fss.ferforge.judge;

import atlantafx.base.theme.PrimerLight;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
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
import tn.fss.ferforge.common.security.SerialFilters;

/**
 * The judge's window (design F5, F18). The form is built from the round's grid (F3). Pressing send
 * signs the evaluation and puts it in the outbox on this laptop (ADR 0014), which a background loop
 * sends; the window lists each evaluation of the round with its state, and warns in red while one
 * still waits near the close. The countdown comes from the server and runs on this laptop's
 * monotonic clock; the round is fetched again every 30 s, so an extension or a close shows up.
 */
public final class JudgeApp extends Application {

    private static final int REGISTRY_PORT = 1099;

    private final TextField host = new TextField(System.getenv().getOrDefault("FERFORGE_HOST", "localhost"));
    private final PasswordField code = new PasswordField();
    private final ComboBox<TeamView> team = new ComboBox<>();
    private final VBox formBox = new VBox(14);
    private final Label total = new Label();
    private final Label status = new Label("Not connected");
    private final Label countdown = new Label();
    private final Label warning = new Label();
    private final ListView<String> evaluations = new ListView<>();
    private ClientIdentity identity;
    private Outbox outbox;
    private volatile JudgeClient client;
    private volatile Delivery delivery;
    private DeliveryLoop loop;
    private EvaluationForm form;
    private RoundView round;

    @Override
    public void start(Stage stage) throws Exception {
        SerialFilters.installJvmFilter();
        Application.setUserAgentStylesheet(new PrimerLight().getUserAgentStylesheet());
        String profile = System.getenv().getOrDefault("FERFORGE_JUDGE_PROFILE", "judge");
        Path folder = Path.of(System.getProperty("user.home"), ".ferforge");
        identity = ClientIdentity.loadOrCreate(folder.resolve(profile + ".properties"));
        outbox = Outbox.open(folder.resolve(profile + "-outbox.json"));

        Button connect = new Button("Connect");
        Button enroll = new Button("Enroll");
        Button send = new Button("Sign and send");
        code.setPromptText("one-time code from the organizer");
        connect.setOnAction(e -> connect());
        enroll.setOnAction(e -> {
            JudgeClient c = client;
            String typed = code.getText().trim();
            if (c == null) {
                status.setText("Connect first");
                return;
            }
            background(() -> {
                var result = c.enroll(typed);
                Platform.runLater(() -> {
                    status.setText(result.accepted() ? "Enrolled as " + result.judgeId() : "Refused: " + result.reason());
                    code.clear();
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
        warning.setStyle("-fx-text-fill: -color-danger-fg; -fx-font-weight: bold;");
        warning.setWrapText(true);
        evaluations.setPrefHeight(130);
        evaluations.setPlaceholder(new Label("No evaluation in this round yet"));

        GridPane top = new GridPane();
        top.setHgap(8);
        top.setVgap(8);
        top.addRow(0, new Label("Server"), host, connect);
        top.addRow(1, new Label("Enrollment code"), code, enroll);
        top.addRow(2, new Label("Team"), team);
        ScrollPane scroll = new ScrollPane(formBox);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        HBox bottom = new HBox(16, total, send, countdown);
        VBox root = new VBox(12, top, scroll, bottom, warning, new Label("Your evaluations in this round"), evaluations, status);
        root.setPadding(new Insets(16));

        repeat(Duration.seconds(1), this::tick);
        repeat(Duration.seconds(30), this::refreshRound);
        if (!outbox.problem().isEmpty()) {
            status.setText(outbox.problem());
        }
        stage.setTitle("Fer forgé: judge");
        stage.setScene(new Scene(root, 760, 820));
        stage.show();
    }

    private void connect() {
        String server = host.getText().trim();
        background(() -> {
            JudgeClient connected = JudgeClient.connect(server, REGISTRY_PORT, identity);
            RoundView view = connected.refreshRound();
            Platform.runLater(() -> {
                client = connected;
                if (loop != null) {
                    loop.close();
                }
                delivery = new Delivery(outbox, null, () -> JudgeClient.lookUp(server, REGISTRY_PORT), connected::pinnedServerKey,
                        Math::random);
                loop = new DeliveryLoop(delivery, () -> Platform.runLater(this::showOutbox));
                loop.wake(); // evaluations left from an earlier session leave now
                showRound(view);
            });
        });
    }

    private void refreshRound() {
        JudgeClient c = client;
        if (c != null) {
            background(() -> {
                RoundView view = c.refreshRound();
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
        status.setText((view.roundId().isEmpty() ? "No round open yet" : "Round " + view.roundId() + (view.open() ? " is open" : " is closed"))
                + identity.id().map(id -> ", you are " + id).orElse(", enroll with your code"));
        showOutbox();
    }

    private void showOutbox() {
        if (round == null) {
            return;
        }
        Map<String, String> names = round.teams().stream().collect(Collectors.toMap(TeamView::id, TeamView::name));
        evaluations.getItems().setAll(JudgeStatus.lines(outbox.entries(), round.roundId(), names));
        TeamView selected = team.getValue();
        team.getItems().setAll(round.teams()); // redraws each team's mark
        team.setValue(selected);
        tick();
    }

    private void buildForm(Grid grid) {
        form = new EvaluationForm(grid);
        formBox.getChildren().setAll(new EvaluationFormView(form, this::updateTotal).node());
        updateTotal();
    }

    private void updateTotal() {
        int max = form.grid().criteriaMaxTenths() + form.grid().bonusMaxTenths();
        total.setText(String.format(Locale.ROOT, "Total: %.1f / %.1f", form.totalTenths() / 10.0, max / 10.0));
    }

    private void sendEvaluation() {
        JudgeClient c = client;
        if (c == null || form == null || team.getValue() == null) {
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
            SignedScore score = c.sign(teamId, marks, words);
            outbox.add(score, System.currentTimeMillis());
            loop.wake();
            Platform.runLater(() -> {
                status.setText("Saved on this laptop; sending it now");
                buildForm(form.grid()); // a fresh form for the next team
                showOutbox();
            });
        });
    }

    private void tick() {
        JudgeClient c = client;
        long left = c == null ? 0 : c.remainingMillis();
        boolean open = round != null && round.open() && left > 0;
        countdown.setText(round == null || round.roundId().isEmpty() ? ""
                : open ? "Time left: " + JudgeStatus.minutesAndSeconds(left) : "Round closed");
        Delivery d = delivery;
        warning.setText(round == null ? "" : JudgeStatus.warning(outbox.entries(), round.roundId(), open, left,
                d == null ? "" : d.problem()));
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
        if (loop != null) {
            loop.close();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
