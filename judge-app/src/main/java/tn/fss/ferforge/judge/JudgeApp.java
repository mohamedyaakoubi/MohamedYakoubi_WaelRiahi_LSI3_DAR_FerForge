package tn.fss.ferforge.judge;

import java.nio.file.Path;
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
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.security.SerialFilters;

/**
 * The judge's window (design F18). Network calls run off the screen thread; the countdown comes
 * from the server and runs on this laptop's monotonic clock, never on its date.
 */
public final class JudgeApp extends Application {

    private final TextField host = new TextField(System.getenv().getOrDefault("FERFORGE_HOST", "localhost"));
    private final TextField code = new TextField();
    private final TextField name = new TextField();
    private final ComboBox<String> team = new ComboBox<>();
    private final Spinner<Double> mark = new Spinner<>(0.0, 10.0, 5.0, 0.5);
    private final Label status = new Label("Not connected");
    private final Label countdown = new Label("");

    private JudgeClient client;
    private long deadlineNanos;

    @Override
    public void start(Stage stage) throws Exception {
        SerialFilters.installJvmFilter();
        Path identityFile = Path.of(System.getProperty("user.home"), ".ferforge",
                System.getenv().getOrDefault("FERFORGE_JUDGE_PROFILE", "judge") + ".properties");
        ClientIdentity identity = ClientIdentity.loadOrCreate(identityFile);

        Button connect = new Button("Connect");
        Button enroll = new Button("Enroll");
        Button send = new Button("Send score");
        connect.setOnAction(e -> background(() -> {
            client = JudgeClient.connect(host.getText().trim(), 1099, identity);
            RoundView round = client.round();
            Platform.runLater(() -> showRound(round, identity));
        }));
        enroll.setOnAction(e -> background(() -> {
            var result = client.enroll(code.getText().trim(), name.getText().trim());
            Platform.runLater(() -> status.setText(result.accepted() ? "Enrolled as " + result.judgeId() : "Refused: " + result.reason()));
        }));
        send.setOnAction(e -> background(() -> {
            int tenths = (int) Math.round(mark.getValue() * 10);
            var result = client.send(team.getValue(), tenths);
            Platform.runLater(() -> status.setText(result.receipt().accepted()
                    ? "Accepted at position " + result.receipt().position() + (result.receiptVerified() ? ", receipt verified" : ", RECEIPT NOT VERIFIED")
                    + " (" + result.roundTripMillis() + " ms)"
                    : "Refused: " + result.receipt().reason()));
        }));

        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(8);
        form.addRow(0, new Label("Server"), host, connect);
        form.addRow(1, new Label("Enrollment code"), code);
        form.addRow(2, new Label("Your name"), name, enroll);
        form.addRow(3, new Label("Team"), team);
        form.addRow(4, new Label("Mark"), mark, send);
        VBox root = new VBox(12, form, countdown, status);
        root.setPadding(new Insets(16));

        Timeline tick = new Timeline(new KeyFrame(Duration.seconds(1), e -> updateCountdown()));
        tick.setCycleCount(Timeline.INDEFINITE);
        tick.play();

        stage.setTitle("Fer forgé: judge");
        stage.setScene(new Scene(root, 520, 320));
        stage.show();
    }

    private void showRound(RoundView round, ClientIdentity identity) {
        team.setItems(FXCollections.observableArrayList(round.teams()));
        if (!round.teams().isEmpty()) {
            team.getSelectionModel().selectFirst();
        }
        deadlineNanos = System.nanoTime() + round.remainingMillis() * 1_000_000L;
        status.setText("Connected to round " + round.roundId() + identity.id().map(id -> " as " + id).orElse(" (enroll first)"));
    }

    private void updateCountdown() {
        if (deadlineNanos == 0) {
            return;
        }
        long left = Math.max(0, (deadlineNanos - System.nanoTime()) / 1_000_000_000L);
        countdown.setText(left == 0 ? "Round closed" : String.format("Time left: %d:%02d", left / 60, left % 60));
    }

    private void background(ThrowingRunnable action) {
        Thread worker = new Thread(() -> {
            try {
                action.run();
            } catch (Exception ex) {
                Platform.runLater(() -> status.setText("Error: " + ex.getClass().getSimpleName() + " " + String.valueOf(ex.getMessage())));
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
