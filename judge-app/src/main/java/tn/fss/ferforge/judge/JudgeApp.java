package tn.fss.ferforge.judge;

import atlantafx.base.theme.PrimerLight;
import java.nio.file.Path;
import java.util.Locale;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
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
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.TeamView;
import tn.fss.ferforge.common.security.SerialFilters;

/**
 * The judge's window (design F18). The form is built from the round's grid (F3): each criterion
 * shows its English label with the grid's original wording under it, a mark on its step, and a
 * comment that becomes required for 0, the full mark or below half. Network calls run off the
 * screen thread; the countdown comes from the server and runs on this laptop's monotonic clock.
 */
public final class JudgeApp extends Application {

    private final TextField host = new TextField(System.getenv().getOrDefault("FERFORGE_HOST", "localhost"));
    private final PasswordField code = new PasswordField();
    private final ComboBox<TeamView> team = new ComboBox<>();
    private final VBox formBox = new VBox(14);
    private final Label total = new Label();
    private final Label status = new Label("Not connected");
    private final Label countdown = new Label();
    private JudgeClient client;
    private ClientIdentity identity;
    private EvaluationForm form;
    private long deadlineNanos;

    @Override
    public void start(Stage stage) throws Exception {
        SerialFilters.installJvmFilter();
        Application.setUserAgentStylesheet(new PrimerLight().getUserAgentStylesheet());
        identity = ClientIdentity.loadOrCreate(Path.of(System.getProperty("user.home"), ".ferforge",
                System.getenv().getOrDefault("FERFORGE_JUDGE_PROFILE", "judge") + ".properties"));

        Button connect = new Button("Connect");
        Button enroll = new Button("Enroll");
        Button send = new Button("Sign and send");
        code.setPromptText("one-time code from the organizer");
        connect.setOnAction(e -> background(() -> {
            client = JudgeClient.connect(host.getText().trim(), 1099, identity);
            RoundView round = client.round();
            Platform.runLater(() -> showRound(round));
        }));
        enroll.setOnAction(e -> background(() -> {
            var result = client.enroll(code.getText().trim());
            Platform.runLater(() -> {
                status.setText(result.accepted() ? "Enrolled as " + result.judgeId() : "Refused: " + result.reason());
                code.clear();
            });
        }));
        send.setOnAction(e -> sendEvaluation());
        team.setConverter(new StringConverter<>() {
            @Override
            public String toString(TeamView t) {
                return t == null ? "" : t.name();
            }

            @Override
            public TeamView fromString(String s) {
                return null;
            }
        });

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
        VBox root = new VBox(12, top, scroll, bottom, status);
        root.setPadding(new Insets(16));

        Timeline tick = new Timeline(new KeyFrame(Duration.seconds(1), e -> updateCountdown()));
        tick.setCycleCount(Timeline.INDEFINITE);
        tick.play();

        stage.setTitle("Fer forgé: judge");
        stage.setScene(new Scene(root, 760, 720));
        stage.show();
    }

    private void showRound(RoundView round) {
        team.setItems(FXCollections.observableArrayList(round.teams()));
        if (!round.teams().isEmpty()) {
            team.getSelectionModel().selectFirst();
        }
        deadlineNanos = round.open() ? System.nanoTime() + round.remainingMillis() * 1_000_000L : 0;
        if (round.grid() != null && (form == null || !form.grid().equals(round.grid()))) {
            buildForm(round.grid());
        }
        status.setText((round.roundId().isEmpty() ? "No round open yet" : "Round " + round.roundId() + (round.open() ? " is open" : " is closed"))
                + identity.id().map(id -> ", you are " + id).orElse(", enroll with your code"));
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
        if (client == null || form == null || team.getValue() == null) {
            status.setText("Connect first");
            return;
        }
        String missing = form.missingComment();
        if (missing != null) {
            status.setText("A comment is required for: " + form.grid().criterion(missing).orElseThrow().label());
            return;
        }
        String teamId = team.getValue().id();
        background(() -> {
            var result = client.send(teamId, form.marks(), form.words());
            RoundView round = client.round();
            Platform.runLater(() -> {
                status.setText(result.receipt().accepted()
                        ? "Accepted at record position " + result.receipt().position()
                        + (result.receiptVerified() ? ", receipt verified" : ", RECEIPT NOT VERIFIED") + " (" + result.roundTripMillis() + " ms)"
                        : "Refused: " + result.receipt().reason());
                if (result.receipt().accepted()) {
                    buildForm(round.grid()); // a fresh form for the next team
                }
            });
        });
    }

    private void updateCountdown() {
        if (deadlineNanos == 0) {
            countdown.setText("");
            return;
        }
        long left = Math.max(0, (deadlineNanos - System.nanoTime()) / 1_000_000_000L);
        countdown.setText(left == 0 ? "Round closed" : String.format(Locale.ROOT, "Time left: %d:%02d", left / 60, left % 60));
    }

    private void background(ThrowingRunnable action) {
        Thread worker = new Thread(() -> {
            try {
                action.run();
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

    public static void main(String[] args) {
        launch(args);
    }
}
