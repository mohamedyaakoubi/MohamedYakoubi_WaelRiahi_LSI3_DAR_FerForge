package tn.fss.ferforge.judge;

import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import tn.fss.ferforge.common.dto.BonusItem;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.Grid;

/**
 * The judge's form as screen controls, built from the grid (design F3, section 10): per criterion
 * its English label, the grid's original wording under it, a mark on its step and a comment that
 * says when it is required; then the bonus boxes, each with a one-line reason; then the two-part
 * final comment if the grid asks for one. Every change goes into the {@link EvaluationForm}.
 */
final class EvaluationFormView {

    private final EvaluationForm form;
    private final Runnable onChange;
    private final VBox root = new VBox(14);

    EvaluationFormView(EvaluationForm form, Runnable onChange) {
        this.form = form;
        this.onChange = onChange;
        Grid grid = form.grid();
        grid.criteria().forEach(this::addCriterion);
        if (!grid.bonusItems().isEmpty()) {
            root.getChildren().add(heading("Bonus boxes (optional, each needs a one-line reason)"));
            grid.bonusItems().forEach(this::addBonus);
        }
        if (grid.finalCommentRequired()) {
            addFinalComment();
        }
    }

    Node node() {
        return root;
    }

    private void addCriterion(Criterion c) {
        Spinner<Double> mark = new Spinner<>(0.0, c.maxTenths() / 10.0, form.mark(c.id()) / 10.0, c.stepTenths() / 10.0);
        mark.setPrefWidth(110);
        TextField comment = new TextField();
        Label hint = new Label();
        hint.setStyle("-fx-font-size: 11px;");
        Runnable refresh = () -> {
            boolean required = form.commentRequired(c.id());
            comment.setPromptText(required ? "Comment required for this mark" : "Comment (optional)");
            hint.setText(required ? "A comment is required for a mark of 0, the full mark, or below half." : "");
            onChange.run();
        };
        mark.valueProperty().addListener((obs, old, value) -> {
            form.mark(c.id(), (int) Math.round(value * 10));
            refresh.run();
        });
        comment.textProperty().addListener((obs, old, text) -> form.comment(c.id(), text));
        HBox.setHgrow(comment, Priority.ALWAYS);
        refresh.run();
        Label title = new Label(c.label());
        title.setWrapText(true);
        title.setStyle("-fx-font-weight: bold;");
        root.getChildren().add(new VBox(4, title, original(c.labelFr()), new HBox(8, mark, comment), hint));
    }

    private void addBonus(BonusItem b) {
        CheckBox box = new CheckBox(b.label());
        box.setWrapText(true);
        TextField why = new TextField();
        why.setPromptText("Why, in one line");
        why.disableProperty().bind(box.selectedProperty().not());
        Runnable apply = () -> {
            form.bonus(b.id(), box.isSelected() ? why.getText() : null);
            onChange.run();
        };
        box.selectedProperty().addListener((obs, old, on) -> apply.run());
        why.textProperty().addListener((obs, old, text) -> apply.run());
        root.getChildren().add(new VBox(4, box, original(b.labelFr()), why));
    }

    private void addFinalComment() {
        TextArea works = area("What works (at least one full sentence)");
        TextArea improve = area("What to improve (at least one full sentence)");
        Runnable apply = () -> form.finalComment(works.getText(), improve.getText());
        works.textProperty().addListener((obs, old, text) -> apply.run());
        improve.textProperty().addListener((obs, old, text) -> apply.run());
        root.getChildren().addAll(heading("Final comment"), works, improve);
    }

    private static Label heading(String text) {
        Label label = new Label(text);
        label.setStyle("-fx-font-weight: bold;");
        return label;
    }

    private static Label original(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.setStyle("-fx-font-size: 11px; -fx-opacity: 0.75;");
        return label;
    }

    private static TextArea area(String prompt) {
        TextArea area = new TextArea();
        area.setPromptText(prompt);
        area.setPrefRowCount(3);
        area.setWrapText(true);
        return area;
    }
}
