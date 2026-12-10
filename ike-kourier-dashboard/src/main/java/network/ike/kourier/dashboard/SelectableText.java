package network.ike.kourier.dashboard;

import javafx.geometry.Orientation;
import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.MenuItem;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Path;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

import java.lang.ref.WeakReference;
import java.util.List;

/**
 * Text a person can select and copy but not change, which reads as a label: drag to select,
 * double-click for a word, triple-click for all, and Copy with the shortcut or the context menu.
 * It wraps at its width and is as tall as its text. After the IKE Dashboard's text of the same
 * name, without its bold names.
 *
 * <p>A style set on it with {@link #setStyle} is given to its text, with {@code -fx-text-fill}
 * read as {@code -fx-fill}, so it takes the same styles as a label.
 */
final class SelectableText extends Region {

    /** How wide a dialog's text is. */
    static final double DIALOG_WIDTH = 440;

    private static final Color SELECTION = Color.web("#b3d7ff");
    private static final KeyCombination COPY = new KeyCodeCombination(KeyCode.C, KeyCombination.SHORTCUT_DOWN);
    private static final KeyCombination SELECT_ALL = new KeyCodeCombination(KeyCode.A, KeyCombination.SHORTCUT_DOWN);

    /** The one text with a selection: choosing in another clears it, as in a document. */
    private static WeakReference<SelectableText> selecting = new WeakReference<>(null);

    private final TextFlow flow = new TextFlow();
    private final Text run = new Text();
    private final Path highlight = new Path();
    private final double fixedWidth;
    private String plain = "";
    private int anchor;
    private int start;
    private int end;

    private SelectableText(String text, double fixedWidth) {
        this.fixedWidth = fixedWidth;
        getStyleClass().add("selectable-text");
        highlight.setFill(SELECTION);
        highlight.setStroke(null);
        highlight.setManaged(false);
        highlight.setMouseTransparent(true);
        flow.setMouseTransparent(true);
        flow.getChildren().add(run);
        getChildren().addAll(highlight, flow);
        setCursor(Cursor.TEXT);
        setFocusTraversable(false);
        styleProperty().addListener((observable, was, now) -> styleRun());
        setOnMousePressed(event -> {
            if (event.getButton() != MouseButton.PRIMARY) {
                return;
            }
            requestFocus();
            claimSelection();
            int at = indexAt(event.getX(), event.getY());
            switch (event.getClickCount()) {
                case 1 -> {
                    anchor = at;
                    select(at, at);
                }
                case 2 -> selectWordAt(at);
                default -> selectAll();
            }
        });
        setOnMouseDragged(event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                int at = indexAt(event.getX(), event.getY());
                select(Math.min(anchor, at), Math.max(anchor, at));
            }
        });
        setOnKeyPressed(event -> {
            if (COPY.match(event)) {
                copy();
                event.consume();
            } else if (SELECT_ALL.match(event)) {
                selectAll();
                event.consume();
            }
        });
        setOnContextMenuRequested(event -> {
            MenuItem copy = new MenuItem("Copy");
            copy.setOnAction(action -> copy());
            MenuItem all = new MenuItem("Select All");
            all.setOnAction(action -> {
                claimSelection();
                selectAll();
            });
            new ContextMenu(copy, all).show(this, event.getScreenX(), event.getScreenY());
            event.consume();
        });
        setText(text);
        styleRun();
    }

    /**
     * Text as wide as its longest line unless laid out narrower, when it wraps.
     *
     * @param text the text
     * @return the selectable text
     */
    static SelectableText of(String text) {
        return new SelectableText(text, -1);
    }

    /**
     * Text that wraps at the given width unless laid out otherwise.
     *
     * @param text  the text
     * @param width the width it wraps at
     * @return the selectable text
     */
    static SelectableText of(String text, double width) {
        return new SelectableText(text, width);
    }

    /**
     * Makes a dialog's words selectable: its header text becomes a selectable heading above its
     * content text. Call it once the dialog's texts are set, before showing it.
     *
     * @param dialog the dialog
     * @param <R>    what the dialog answers
     * @return the dialog
     */
    static <R> Dialog<R> in(Dialog<R> dialog) {
        DialogPane pane = dialog.getDialogPane();
        String header = pane.getHeaderText();
        String content = pane.getContentText();
        Node own = pane.getContent();
        if (pane.getHeader() != null || (blank(header) && blank(content) && own == null)) {
            return dialog;
        }
        VBox words = new VBox(10);
        if (!blank(header)) {
            SelectableText heading = of(header, DIALOG_WIDTH);
            heading.setStyle("-fx-font-weight: bold; -fx-font-size: 15px;");
            words.getChildren().add(heading);
        }
        if (own != null) {
            words.getChildren().add(own);
        } else if (!blank(content)) {
            words.getChildren().add(of(content, DIALOG_WIDTH));
        }
        pane.setHeaderText(null);
        pane.setContentText(null);
        pane.setContent(words);
        return dialog;
    }

    /**
     * The text.
     *
     * @return the text
     */
    String getText() {
        return plain;
    }

    /**
     * Sets the text; the selection is cleared when the text changes.
     *
     * @param text the text
     */
    void setText(String text) {
        String now = text == null ? "" : text;
        if (now.equals(plain)) {
            return;
        }
        plain = now;
        run.setText(now);
        anchor = 0;
        select(0, 0);
        requestLayout();
    }

    /**
     * Selects a range of the text.
     *
     * @param from the first character
     * @param to   one past the last
     */
    void select(int from, int to) {
        start = Math.clamp(Math.min(from, to), 0, plain.length());
        end = Math.clamp(Math.max(from, to), 0, plain.length());
        drawSelection();
    }

    /** Selects the whole text. */
    void selectAll() {
        anchor = 0;
        select(0, plain.length());
    }

    /**
     * The selected text.
     *
     * @return what is selected, empty when nothing is
     */
    String selectedText() {
        return plain.substring(start, end);
    }

    /** Copies the selection, or the whole text when nothing is selected. */
    void copy() {
        ClipboardContent content = new ClipboardContent();
        content.putString(start == end ? plain : selectedText());
        Clipboard.getSystemClipboard().setContent(content);
    }

    /** Selects the run of characters around the index that are not spaces. */
    void selectWordAt(int at) {
        int from = Math.min(at, plain.length());
        int to = from;
        while (from > 0 && !Character.isWhitespace(plain.charAt(from - 1))) {
            from--;
        }
        while (to < plain.length() && !Character.isWhitespace(plain.charAt(to))) {
            to++;
        }
        while (to > from && ",.;:)".indexOf(plain.charAt(to - 1)) >= 0) {
            to--;
        }
        anchor = from;
        select(from, to);
    }

    private void claimSelection() {
        SelectableText before = selecting.get();
        if (before != null && before != this) {
            before.select(0, 0);
        }
        selecting = new WeakReference<>(this);
    }

    private int indexAt(double x, double y) {
        Point2D inFlow = new Point2D(x - flow.getLayoutX(), y - flow.getLayoutY());
        return Math.clamp(flow.hitTest(inFlow).getInsertionIndex(), 0, plain.length());
    }

    private void drawSelection() {
        highlight.getElements().setAll(start == end ? List.of() : List.of(flow.getRangeShape(start, end, true)));
    }

    private void styleRun() {
        String own = getStyle() == null ? "" : getStyle().replace("-fx-text-fill", "-fx-fill");
        run.setStyle("-fx-fill: -fx-text-background-color;" + own);
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    @Override
    public Orientation getContentBias() {
        return Orientation.HORIZONTAL;
    }

    @Override
    protected double computePrefWidth(double height) {
        double insets = snappedLeftInset() + snappedRightInset();
        return insets + (fixedWidth > 0 ? fixedWidth : Math.ceil(flow.prefWidth(-1)) + 2);
    }

    @Override
    protected double computeMinWidth(double height) {
        return Math.min(20, computePrefWidth(height));
    }

    @Override
    protected double computePrefHeight(double width) {
        double inner = (width < 0 ? computePrefWidth(-1) : width) - snappedLeftInset() - snappedRightInset();
        return snappedTopInset() + snappedBottomInset() + Math.ceil(flow.prefHeight(Math.max(1, inner)));
    }

    @Override
    protected double computeMinHeight(double width) {
        return computePrefHeight(width);
    }

    @Override
    protected void layoutChildren() {
        double left = snappedLeftInset();
        double top = snappedTopInset();
        double width = getWidth() - left - snappedRightInset();
        flow.resizeRelocate(left, top, width, flow.prefHeight(width));
        highlight.setLayoutX(left);
        highlight.setLayoutY(top);
        drawSelection();
    }
}
