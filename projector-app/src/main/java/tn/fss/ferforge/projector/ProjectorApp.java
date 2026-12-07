package tn.fss.ferforge.projector;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.ui.Look;
import tn.fss.ferforge.ui.Tone;
import tn.fss.ferforge.messaging.BrokerUrls;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;
import tn.fss.ferforge.common.space.SpaceIds;

/**
 * The room's big screen (design F19): a JMS subscriber to the ranking topic that redraws on each
 * event. A light theme, because projectors wash dark ones out. The subscription reconnects by
 * itself, the broker hands it the current ranking when it (re)subscribes (ADR 0013), and the footer
 * says whether what the room sees is live (threat model T37).
 */
public final class ProjectorApp extends Application {

    /** One line of the table, ready to show. */
    record Line(String rank, String team, String average, String evaluations) {}

    private volatile RankingBoard board = new RankingBoard();
    private final javafx.scene.control.TextField serverField = new javafx.scene.control.TextField();
    private final javafx.scene.control.TextField spaceField = new javafx.scene.control.TextField();
    private HBox connectBar;
    private final TableView<Line> table = new TableView<>();
    private final Label header = new Label("Fer forgé: live ranking");
    private final Label round = new Label();
    private final Label footer = Look.chip("Connecting to the server", Tone.WARN);
    private volatile EventSubscriber subscriber;
    private boolean connected;
    private LocalTime lastUpdate;
    private LocalTime disconnectedSince;

    @Override
    public void start(Stage stage) {
        SerialFilters.installJvmFilter();
        // the room PC types the server's address and the organizer's space once; both are remembered
        java.util.Properties saved = ProjectorSettings.load();
        serverField.setText(System.getenv().getOrDefault("FERFORGE_HOST", saved.getProperty("server", "")));
        serverField.setPromptText("server address, for example ferforge-1");
        spaceField.setText(System.getenv().getOrDefault("FERFORGE_SPACE", saved.getProperty("space", SpaceIds.MAIN)));
        spaceField.setPromptText("space, from the organizer");
        javafx.scene.control.Button show = new javafx.scene.control.Button("Show the ranking");
        show.setOnAction(e -> connect());
        connectBar = new HBox(8, new Label("Server"), serverField, new Label("Space"), spaceField, show);
        connectBar.setAlignment(Pos.CENTER_LEFT);

        header.getStyleClass().add("projector-title");
        round.getStyleClass().add("projector-round");
        table.getColumns().add(column("#", Line::rank, 90, "projector-rank"));
        table.getColumns().add(column("Team", Line::team, 560, null));
        table.getColumns().add(column("Average", Line::average, 260, "num"));
        table.getColumns().add(column("Evaluations", Line::evaluations, 200, "num"));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getStyleClass().add("projector-table");
        table.setPlaceholder(new Label("No round yet"));
        table.setFocusTraversable(false);
        VBox.setVgrow(table, Priority.ALWAYS);
        footer.getStyleClass().add("projector-foot");
        footer.setMinWidth(Region.USE_PREF_SIZE); // the live state is never cut
        Label rule = new Label("Public data only: names, averages, counts.");
        rule.getStyleClass().add("projector-note");
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        Region titleGap = new Region();
        HBox.setHgrow(titleGap, Priority.ALWAYS);
        HBox top = new HBox(16, header, titleGap, round);
        top.setAlignment(Pos.BASELINE_LEFT);
        HBox bottom = new HBox(16, footer, gap, rule);
        bottom.setAlignment(Pos.CENTER_LEFT);
        VBox root = new VBox(18, connectBar, top, table, bottom);
        connectBar.managedProperty().bind(connectBar.visibleProperty());
        header.setOnMouseClicked(e -> connectBar.setVisible(true)); // a click on the title brings the bar back
        root.setPadding(new Insets(28, 36, 24, 36));
        Scene scene = new Scene(root, 1280, 720);
        Look.install(scene, false); // light only: projectors wash dark themes out
        redraw();

        if (!serverField.getText().isBlank()) {
            connect(); // the address is known (typed before, or given by the environment)
        }

        stage.setTitle("Fer forgé: projector");
        stage.setScene(scene);
        stage.show();
    }

    /** Shows the ranking of the space typed, on the server typed; a new choice replaces the old one. */
    private void connect() {
        String server = serverField.getText().trim();
        String space = SpaceIds.orMain(spaceField.getText().trim().toLowerCase(java.util.Locale.ROOT));
        if (server.isEmpty() || !SpaceIds.valid(space)) {
            Look.setChip(footer, "Type the server's address and the space the organizer gave you", Tone.WARN);
            return;
        }
        ProjectorSettings.save(server, space);
        connectBar.setVisible(false);
        String broker = System.getenv().getOrDefault("FERFORGE_BROKER", BrokerUrls.reconnecting(server, BrokerUrls.PORT));
        // connecting can wait for the broker, so it never runs on the screen thread
        Thread connect = new Thread(() -> subscribe(broker, space), "projector-connect");
        connect.setDaemon(true);
        connect.start();
    }

    private synchronized void subscribe(String broker, String space) {
        try {
            EventSubscriber old = subscriber;
            if (old != null) {
                old.close();
            }
            RankingBoard fresh = new RankingBoard();
            board = fresh;
            Platform.runLater(this::redraw);
            subscriber = new EventSubscriber(broker, Topics.ranking(space), json -> {
                if (fresh.apply(RankingEvent.fromJson(json))) {
                    Platform.runLater(() -> {
                        lastUpdate = LocalTime.now();
                        redraw();
                    });
                }
            }, new EventSubscriber.ConnectionWatcher() {
                @Override
                public void interrupted() {
                    Platform.runLater(() -> {
                        connected = false;
                        disconnectedSince = LocalTime.now();
                        redraw();
                    });
                }

                @Override
                public void resumed() {
                    Platform.runLater(() -> {
                        connected = true;
                        disconnectedSince = null;
                        redraw();
                    });
                }
            });
            Platform.runLater(() -> {
                connected = true;
                redraw();
            });
        } catch (Exception e) {
            Platform.runLater(() -> Look.setChip(footer, "Cannot reach the broker: " + e.getMessage(), Tone.BAD));
        }
    }

    private static TableColumn<Line, String> column(String title, java.util.function.Function<Line, String> value, double width,
            String styleClass) {
        TableColumn<Line, String> column = new TableColumn<>(title);
        if (styleClass != null) {
            column.getStyleClass().add(styleClass);
        }
        column.setCellValueFactory(cell -> new SimpleStringProperty(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        column.setSortable(false);
        return column;
    }

    static List<Line> lines(List<RankingEvent.Row> rows, int maxTenths) {
        List<Line> lines = new ArrayList<>();
        for (RankingEvent.Ranked ranked : RankingEvent.ranked(rows)) {
            RankingEvent.Row row = ranked.row();
            lines.add(new Line(ranked.rank() == 0 ? "" : String.valueOf(ranked.rank()), row.name(),
                    row.count() == 0 ? "No score yet"
                            : String.format(Locale.ROOT, "%.1f / %.1f", row.averageTenths() / 10.0, maxTenths / 10.0),
                    String.valueOf(row.count())));
        }
        return lines;
    }

    /** Above this many teams the rows get smaller, so the whole ranking stays on the screen. */
    static boolean isDense(int teams) {
        return teams > 10;
    }

    private void redraw() {
        List<Line> shown = lines(board.rows(), board.maxTenths());
        table.getItems().setAll(shown);
        table.getStyleClass().remove("dense");
        if (isDense(shown.size())) {
            table.getStyleClass().add("dense");
        }
        header.setText("Fer forgé: live ranking");
        round.setText(board.roundId().isEmpty() ? "" : "Round " + board.roundId());
        Look.setChip(footer, ProjectorStatus.footer(connected, board.lastSeq(), lastUpdate, disconnectedSince),
                ProjectorStatus.tone(connected));
    }

    @Override
    public void stop() throws Exception {
        EventSubscriber current = subscriber;
        if (current != null) {
            current.close();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
