package tn.fss.ferforge.projector;

import atlantafx.base.theme.PrimerLight;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;

/**
 * The room's big screen (design F19): a JMS subscriber to the ranking topic that redraws on each
 * event. A light theme, because projectors wash dark ones out.
 */
public final class ProjectorApp extends Application {

    /** One line of the table, ready to show. */
    record Line(String rank, String team, String average, String evaluations) {}

    private final RankingBoard board = new RankingBoard();
    private final TableView<Line> table = new TableView<>();
    private final Label header = new Label("Fer forgé: live ranking");
    private final Label footer = new Label("Waiting for the first event");
    private EventSubscriber subscriber;

    @Override
    public void start(Stage stage) throws Exception {
        SerialFilters.installJvmFilter();
        Application.setUserAgentStylesheet(new PrimerLight().getUserAgentStylesheet());
        String broker = System.getenv().getOrDefault("FERFORGE_BROKER",
                "tcp://" + System.getenv().getOrDefault("FERFORGE_HOST", "localhost") + ":61616");

        header.setStyle("-fx-font-size: 30px; -fx-font-weight: bold;");
        table.getColumns().add(column("#", Line::rank, 70));
        table.getColumns().add(column("Team", Line::team, 420));
        table.getColumns().add(column("Average", Line::average, 220));
        table.getColumns().add(column("Evaluations", Line::evaluations, 180));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setStyle("-fx-font-size: 24px;");
        table.setPlaceholder(new Label("No round yet"));
        VBox.setVgrow(table, Priority.ALWAYS);
        VBox root = new VBox(16, header, table, footer);
        root.setPadding(new Insets(24));

        subscriber = new EventSubscriber(broker, Topics.RANKING, json -> {
            if (board.apply(RankingEvent.fromJson(json))) {
                Platform.runLater(this::redraw);
            }
        });

        stage.setTitle("Fer forgé: projector");
        stage.setScene(new Scene(root, 1000, 650));
        stage.show();
    }

    private static TableColumn<Line, String> column(String title, java.util.function.Function<Line, String> value, double width) {
        TableColumn<Line, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new SimpleStringProperty(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        column.setSortable(false);
        return column;
    }

    static List<Line> lines(List<RankingEvent.Row> rows, int maxTenths) {
        List<Line> lines = new ArrayList<>();
        int rank = 1;
        for (RankingEvent.Row row : rows) {
            lines.add(new Line(String.valueOf(rank++), row.name(),
                    String.format(Locale.ROOT, "%.1f / %.1f", row.averageTenths() / 10.0, maxTenths / 10.0),
                    String.valueOf(row.count())));
        }
        return lines;
    }

    private void redraw() {
        table.getItems().setAll(lines(board.rows(), board.maxTenths()));
        header.setText("Fer forgé: live ranking, round " + board.roundId());
        footer.setText("Update #" + board.lastSeq());
    }

    @Override
    public void stop() throws Exception {
        if (subscriber != null) {
            subscriber.close();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
