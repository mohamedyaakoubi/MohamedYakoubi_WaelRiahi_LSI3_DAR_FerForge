package tn.fss.ferforge.projector;

import java.util.Locale;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.stage.Stage;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;

/** The projector screen (design F19): subscribes to the ranking topic and redraws on each event. */
public final class ProjectorApp extends Application {

    private final RankingBoard board = new RankingBoard();
    private final ListView<String> list = new ListView<>();
    private final Label footer = new Label("Waiting for the first score");
    private EventSubscriber subscriber;

    @Override
    public void start(Stage stage) throws Exception {
        SerialFilters.installJvmFilter();
        String broker = System.getenv().getOrDefault("FERFORGE_BROKER",
                "tcp://" + System.getenv().getOrDefault("FERFORGE_HOST", "localhost") + ":61616");
        Label title = new Label("Fer forgé: live ranking");
        title.setFont(Font.font(32));
        list.setStyle("-fx-font-size: 26px;");
        VBox root = new VBox(16, title, list, footer);
        root.setPadding(new Insets(24));

        subscriber = new EventSubscriber(broker, Topics.RANKING, json -> {
            RankingEvent event = RankingEvent.fromJson(json);
            if (board.apply(event)) {
                Platform.runLater(this::redraw);
            }
        });

        stage.setTitle("Fer forgé: projector");
        stage.setScene(new Scene(root, 900, 600));
        stage.show();
    }

    private void redraw() {
        var lines = FXCollections.<String>observableArrayList();
        int rank = 1;
        for (RankingEvent.Row row : board.rows()) {
            lines.add(String.format(Locale.ROOT, "%d.  %-20s  %5.1f / 10   (%d marks)", rank++, row.teamId(),
                    row.averageTenths() / 10.0, row.count()));
        }
        list.setItems(lines);
        footer.setText("Update #" + board.lastSeq() + (board.missedEvents() > 0 ? ", missed " + board.missedEvents() : ""));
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
