package network.ike.kourier.curator.view;

import java.util.Map;
import javafx.scene.image.ImageView;
import javafx.scene.image.Image;
import javafx.scene.control.Tooltip;
import javafx.scene.Node;
import javafx.scene.Cursor;
import javafx.beans.value.ObservableDoubleValue;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import jfx.incubator.scene.control.richtext.StyleResolver;
import jfx.incubator.scene.control.richtext.TextPos;
import jfx.incubator.scene.control.richtext.model.RichParagraph;
import jfx.incubator.scene.control.richtext.model.StyleAttributeMap;
import jfx.incubator.scene.control.richtext.model.StyledTextModelViewOnlyBase;

import java.util.List;
import java.util.Optional;

/**
 * The lines of a message as the rich text control's model: read-only, one paragraph to a line.
 * How each kind of line is drawn is decided here.
 */
final class MessageModel extends StyledTextModelViewOnlyBase {

    private static final Color MUTED = Color.gray(0.42);
    private static final Color QUOTED = Color.gray(0.30);
    private static final Color LINK = Color.web("#0b57d0");
    private static final Color TINT = Color.gray(0.5, 0.10);
    private static final Color RULE = Color.gray(0.5, 0.45);
    private static final String FIXED = "Monospaced";

    /** How far a level of quoting or of a list moves a line to the right. */
    static final double STEP = 18;

    private final List<MessageLines.Line> lines;
    private final Map<String, Drawn> pictures;
    private final ObservableDoubleValue width;
    private final double size = Font.getDefault().getSize();

    /**
     * Makes the model.
     *
     * @param lines the lines
     */
    MessageModel(List<MessageLines.Line> lines) {
        this(lines, Map.of(), new SimpleDoubleProperty(0));
    }

    /**
     * A model of lines, some with pictures.
     *
     * @param lines    the lines
     * @param pictures the pictures that are shown, by name
     * @param width    the width of the control the lines are drawn in, which a picture is kept within
     */
    MessageModel(List<MessageLines.Line> lines, Map<String, Drawn> pictures, ObservableDoubleValue width) {
        this.lines = List.copyOf(lines);
        this.pictures = Map.copyOf(pictures);
        this.width = width;
    }

    /**
     * A picture as it is drawn.
     *
     * @param image  the picture
     * @param wanted the width it is drawn at when there is room: the width the message declares for
     *               it, or its own
     */
    record Drawn(Image image, double wanted) {
    }

    /** The width taken by what is beside a picture: the control's padding and its scroll bar. */
    private static final double BESIDE = 50;

    /** A picture inside a line. A new node is made each time the line is laid out again. */
    private Node picture(Drawn drawn, MessageLines.Piece piece, double left) {
        ImageView view = new ImageView(drawn.image());
        view.getStyleClass().add("curator-picture");
        view.setPreserveRatio(true);
        view.setSmooth(true);
        view.fitWidthProperty().bind(Bindings.createDoubleBinding(
                () -> Math.max(16, Math.min(drawn.wanted(), width.get() - left - BESIDE)), width));
        if (!piece.described().isBlank()) {
            view.setAccessibleText(piece.described());
            Tooltip.install(view, new Tooltip(piece.described()));
        }
        if (!piece.link().isEmpty()) {
            view.setCursor(Cursor.HAND);
        }
        return view;
    }

    /**
     * The lines.
     *
     * @return the lines, one to a paragraph
     */
    List<MessageLines.Line> lines() {
        return lines;
    }

    /**
     * The link at a place in the text.
     *
     * @param line      the paragraph
     * @param character the character in it
     * @return the address the character links to, or empty
     */
    Optional<String> linkAt(int line, int character) {
        if (line < 0 || line >= lines.size() || character < 0) {
            return Optional.empty();
        }
        int from = 0;
        for (MessageLines.Piece piece : lines.get(line).pieces()) {
            int to = from + piece.text().length();
            if (character < to) {
                return piece.link().isEmpty() ? Optional.empty() : Optional.of(piece.link());
            }
            from = to;
        }
        return Optional.empty();
    }

    @Override
    public int size() {
        return Math.max(1, lines.size());
    }

    @Override
    public String getPlainText(int index) {
        return index < lines.size() ? lines.get(index).text() : "";
    }

    @Override
    public RichParagraph getParagraph(int index) {
        if (index >= lines.size()) {
            return RichParagraph.builder().build();
        }
        MessageLines.Line line = lines.get(index);
        double left = STEP * (line.quote() + line.indent());
        if (line.kind() == MessageLines.Kind.RULE) {
            return RichParagraph.of(() -> {
                Region stroke = new Region();
                stroke.setMinHeight(1);
                stroke.setPrefHeight(1);
                stroke.setMaxHeight(1);
                stroke.setStyle("-fx-background-color: rgba(128,128,128,0.45);");
                VBox box = new VBox(stroke);
                box.setPadding(new Insets(6, 0, 10, left));
                return box;
            });
        }
        RichParagraph.Builder paragraph = RichParagraph.builder();
        for (MessageLines.Piece piece : line.pieces()) {
            Drawn drawn = piece.image().isEmpty() ? null : pictures.get(piece.image());
            if (drawn != null) {
                paragraph.addInlineNode(() -> picture(drawn, piece, left));
            } else if (!piece.text().isEmpty()) {
                paragraph.addSegment(piece.text(), style(line, piece));
            }
        }
        StyleAttributeMap.Builder attributes = StyleAttributeMap.builder().setSpaceLeft(left);
        switch (line.kind()) {
            case SUBJECT -> attributes.setSpaceBelow(8);
            case HEADER, NOTE -> attributes.setSpaceBelow(3);
            case HEADING -> attributes.setSpaceAbove(line.first() ? 6 : 0).setSpaceBelow(line.last() ? 6 : 0);
            case PREFORMATTED -> attributes.setBackground(TINT).setSpaceBelow(line.last() ? 9 : 0);
            case ITEM -> attributes.setSpaceBelow(line.last() ? 4 : 0);
            default -> attributes.setSpaceBelow(line.last() ? 9 : 0);
        }
        if (line.quote() > 0 && line.kind() != MessageLines.Kind.PREFORMATTED) {
            attributes.setBackground(TINT);
        }
        paragraph.setParagraphAttributes(attributes.build());
        return paragraph.build();
    }

    private StyleAttributeMap style(MessageLines.Line line, MessageLines.Piece piece) {
        StyleAttributeMap.Builder style = StyleAttributeMap.builder().setFontSize(size);
        switch (line.kind()) {
            case SUBJECT -> style.setFontSize(Math.rint(size * 1.35)).setBold(true);
            case HEADING -> style.setFontSize(Math.rint(size * (line.level() <= 1 ? 1.3 : line.level() == 2 ? 1.2
                    : line.level() == 3 ? 1.1 : 1.0))).setBold(true);
            case PREFORMATTED -> style.setFontFamily(FIXED);
            default -> {
            }
        }
        if (line.quote() > 0) {
            style.setTextColor(QUOTED);
        }
        if (piece.bold()) {
            style.setBold(true);
        }
        if (piece.italic()) {
            style.setItalic(true);
        }
        if (piece.code()) {
            style.setFontFamily(FIXED);
        }
        if (piece.struck()) {
            style.setStrikeThrough(true);
        }
        if (piece.muted()) {
            style.setTextColor(MUTED);
        }
        if (!piece.link().isEmpty()) {
            style.setTextColor(LINK).setUnderline(true);
        }
        return style.build();
    }

    @Override
    public StyleAttributeMap getStyleAttributeMap(StyleResolver resolver, TextPos position, boolean forParagraph) {
        return StyleAttributeMap.EMPTY;
    }
}
