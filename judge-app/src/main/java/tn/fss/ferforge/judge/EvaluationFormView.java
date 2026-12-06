package tn.fss.ferforge.judge;

import java.util.function.Consumer;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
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
    /** Asks for advice on one criterion's comment; the answer comes back on the screen thread. */
    @FunctionalInterface
    interface Adviser {
        void ask(String criterionId, int markTenths, String comment, Consumer<String> show);
    }

    private final Runnable onChange;
    private final Adviser adviser;
    private final VBox root = new VBox(14);

    EvaluationFormView(EvaluationForm form, Runnable onChange, Adviser adviser) {
        this.form = form;
        this.onChange = onChange;
        this.adviser = adviser;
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
        hint.getStyleClass().add("hint");
        hint.setWrapText(true);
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
        Label advice = new Label();
        advice.setWrapText(true);
        advice.getStyleClass().add("advice");
        advice.setMaxWidth(Double.MAX_VALUE);
        advice.visibleProperty().bind(advice.textProperty().isNotEmpty());
        hint.managedProperty().bind(hint.textProperty().isNotEmpty());
        advice.managedProperty().bind(advice.textProperty().isNotEmpty());
        Button check = new Button("Check comment");
        check.setTooltip(new Tooltip("Asks an AI whether the comment fits the mark. Advice only: you decide, and you can send without it."));
        BooleanProperty asking = new SimpleBooleanProperty();
        check.disableProperty().bind(asking.or(Bindings.createBooleanBinding(() -> comment.getText().isBlank(), comment.textProperty())));
        check.setOnAction(e -> {
            int askedMark = form.mark(c.id());
            String askedComment = comment.getText();
            asking.set(true);
            advice.setText("Checking. You can go on and send without waiting.");
            adviser.ask(c.id(), askedMark, askedComment, text -> {
                asking.set(false);
                boolean same = askedMark == form.mark(c.id()) && askedComment.equals(comment.getText());
                advice.setText(same ? text : ""); // advice on an older mark or comment would mislead
            });
        });
        mark.valueProperty().addListener((obs, old, value) -> clearUnless(asking, advice));
        comment.textProperty().addListener((obs, old, text) -> clearUnless(asking, advice));
        HBox.setHgrow(comment, Priority.ALWAYS);
        refresh.run();
        Label title = new Label(c.label());
        title.setWrapText(true);
        title.getStyleClass().add("criterion-title");
        Label outOf = new Label("/ " + String.format(java.util.Locale.ROOT, "%.1f", c.maxTenths() / 10.0));
        outOf.getStyleClass().add("muted");
        outOf.setMinWidth(Region.USE_PREF_SIZE);
        HBox inputs = new HBox(8, mark, outOf, comment, check);
        inputs.setAlignment(Pos.CENTER_LEFT);
        VBox block = new VBox(4, title, original(c.labelFr()), inputs, hint, advice);
        block.getStyleClass().add("criterion");
        root.getChildren().add(block);
    }

    private static void clearUnless(BooleanProperty asking, Label advice) {
        if (!asking.get()) {
            advice.setText("");
        }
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
        label.getStyleClass().add("section");
        return label;
    }

    private static Label original(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.getStyleClass().add("original");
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
