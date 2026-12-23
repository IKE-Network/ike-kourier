package network.ike.kourier.curator.view;

import java.util.Map;
import java.util.HashMap;
import javafx.scene.layout.Region;
import javafx.scene.image.ImageView;
import javafx.scene.control.Tooltip;
import javafx.scene.control.Button;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.util.Duration;
import jfx.incubator.scene.control.richtext.RichTextArea;
import jfx.incubator.scene.control.richtext.TextPos;

import java.net.URI;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Where a waiting kourier's message is read: its subject and headers, then its body, as text a
 * person can select and copy from end to end.
 *
 * <p>Nothing is loaded to show a message: a picture is the words of its description, and a link
 * does nothing until a person asks. Pointing at a link shows where it goes, under the message;
 * clicking it offers to open that address in the browser or to copy it. When the sender gave the
 * message in two forms, a control above the message chooses between them.
 */
final class MessagePane extends VBox {

    private final Consumer<URI> open;
    private final RichTextArea area = new RichTextArea();
    private final ToggleButton formatted = new ToggleButton("Formatted");
    private final ToggleButton plain = new ToggleButton("Plain text");
    private final HBox forms = new HBox(formatted, plain);
    private final Button load = new Button("Load Pictures");
    private final Button always = new Button("Always Load from This Sender");
    private final HBox bar = new HBox(8);
    private Pictures pictures = Pictures.NONE;
    private Runnable onLoad = () -> {
    };
    private Consumer<String> onAlways = address -> {
    };
    private final Label goesTo = new Label();
    private final ContextMenu menu = new ContextMenu();
    private MessageModel model = new MessageModel(List.of());
    private Desk.Waiting kourier;
    private Desk.Waiting shownKourier;
    private MessageLines.Form shownForm;
    private int shownPictures;
    private ZoneId zone;

    /**
     * Makes the pane, showing nothing.
     *
     * @param open what opens an address in the browser, when a person asks for it
     */
    MessagePane(Consumer<URI> open) {
        this.open = Objects.requireNonNull(open, "open");
        getStyleClass().add("curator-message");
        setSpacing(4);

        ToggleGroup group = new ToggleGroup();
        formatted.setToggleGroup(group);
        plain.setToggleGroup(group);
        formatted.getStyleClass().add("left-pill");
        plain.getStyleClass().add("right-pill");
        formatted.setSelected(true);
        // One of the two is always chosen: clicking the chosen one leaves it chosen.
        group.selectedToggleProperty().addListener((property, was, now) -> {
            if (now == null) {
                was.setSelected(true);
            } else if (was != null) {
                draw();
            }
        });
        forms.setAlignment(Pos.CENTER_RIGHT);
        load.getStyleClass().add("curator-load-pictures");
        load.setTooltip(new Tooltip("Asks the servers for this message's pictures now. That tells the sender that"
                + " the message was opened, and when."));
        load.setOnAction(event -> {
            asking(true);
            onLoad.run();
        });
        always.getStyleClass().add("curator-always-load");
        always.setOnAction(event -> {
            asking(true);
            onAlways.accept(pictures.sender());
        });
        Region between = new Region();
        HBox.setHgrow(between, Priority.ALWAYS);
        bar.getChildren().addAll(load, always, between, forms);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(0, 0, 2, 0));
        twoForms(false);

        area.setEditable(false);
        area.setWrapText(true);
        area.setDisplayCaret(false);
        // A caret that never blinks: the control's blink animation otherwise runs for as long as the
        // application does, whether or not the caret is shown.
        area.setCaretBlinkPeriod(Duration.ZERO);
        area.setContentPadding(new Insets(10, 14, 10, 14));
        area.setModel(model);
        VBox.setVgrow(area, Priority.ALWAYS);
        area.addEventFilter(MouseEvent.MOUSE_MOVED, event -> point(linkAt(event), event));
        area.addEventFilter(MouseEvent.MOUSE_EXITED, event -> goesTo.setText(""));
        area.addEventFilter(MouseEvent.MOUSE_CLICKED, event -> {
            Optional<String> link = linkAt(event);
            if (link.isPresent() && event.getButton() == MouseButton.PRIMARY && event.isStillSincePress()) {
                offer(link, event.getScreenX(), event.getScreenY());
                event.consume();
            }
        });
        area.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> menu.hide());
        // A filter, so the request is heard before anything inside the control answers it.
        area.addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED, event -> {
            TextPos at = area.getTextPosition(event.getScreenX(), event.getScreenY());
            offer(at == null ? Optional.empty() : model.linkAt(at.index(), at.charIndex()), event.getScreenX(),
                    event.getScreenY());
            event.consume();
        });
        // A selection kept by a control that has left its window fails at every later layout.
        sceneProperty().addListener((property, was, now) -> {
            if (now == null) {
                area.clearSelection();
            }
        });

        goesTo.getStyleClass().add("curator-goes-to");
        goesTo.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        goesTo.setMaxWidth(Double.MAX_VALUE);
        goesTo.setMinHeight(USE_PREF_SIZE);
        goesTo.setStyle("-fx-text-fill: #5f6368;");

        getChildren().addAll(bar, area, goesTo);
    }

    /**
     * Shows a waiting kourier's message, in its designed form.
     *
     * @param kourier the kourier
     * @param zone    the time zone times are written in
     */
    void show(Desk.Waiting kourier, ZoneId zone) {
        this.kourier = Objects.requireNonNull(kourier, "kourier");
        this.zone = Objects.requireNonNull(zone, "zone");
        this.pictures = Pictures.NONE;
        asking(false);
        twoForms(kourier.message().flatMap(Message::plain).isPresent());
        if (formatted.isSelected()) {
            draw();
        } else {
            formatted.setSelected(true);
        }
    }

    /**
     * Shows a remark in place of a message: why a station could not be read.
     *
     * @param text the remark
     */
    void say(String text) {
        kourier = null;
        shownKourier = null;
        pictures = Pictures.NONE;
        twoForms(false);
        set(new MessageModel(MessageLines.remark(text)));
    }

    /** Shows nothing. */
    void clear() {
        say("");
    }

    /**
     * Which form of the body is shown.
     *
     * @return the form
     */
    MessageLines.Form form() {
        return plain.isSelected() ? MessageLines.Form.PLAIN : MessageLines.Form.FORMATTED;
    }

    /**
     * Chooses the form of the body, as clicking the control above the message does.
     *
     * @param form the form
     */
    void form(MessageLines.Form form) {
        (form == MessageLines.Form.PLAIN ? plain : formatted).setSelected(true);
    }

    /**
     * Whether the control that chooses between the two forms is offered.
     *
     * @return whether the message shown has a separate plain form
     */
    boolean offersForms() {
        return forms.isVisible();
    }

    /**
     * What is shown, with nothing of how it is drawn.
     *
     * @return the text, a line to a line
     */
    String text() {
        return model.lines().stream().map(MessageLines.Line::text).collect(Collectors.joining("\n"));
    }

    /**
     * The lines shown.
     *
     * @return the lines
     */
    List<MessageLines.Line> lines() {
        return model.lines();
    }

    /**
     * The rich text control the message is drawn in.
     *
     * @return the control
     */
    RichTextArea area() {
        return area;
    }

    /**
     * What a click on a link offers, as it stands.
     *
     * @return the menu
     */
    ContextMenu menu() {
        return menu;
    }

    /**
     * Gives the pictures the message's station answered with. The message is drawn again with those
     * that may be shown; the bar offers to load those that were not asked for.
     *
     * @param given the station's answer
     */
    void pictures(Pictures given) {
        if (kourier == null) {
            return;
        }
        pictures = Objects.requireNonNull(given, "given");
        asking(false);
        draw();
    }

    /**
     * Says that the station could not give the pictures, so that the person may ask again.
     */
    void picturesFailed() {
        asking(false);
    }

    /**
     * Sets what the person's asking for the pictures does.
     *
     * @param load   run when the person asks for this message's pictures
     * @param always run, with the sender's address, when the person names the sender as safe
     */
    void onPictures(Runnable load, Consumer<String> always) {
        this.onLoad = Objects.requireNonNull(load, "load");
        this.onAlways = Objects.requireNonNull(always, "always");
    }

    /**
     * The button that loads this message's pictures.
     *
     * @return the button
     */
    Button load() {
        return load;
    }

    /**
     * The button that names this message's sender as safe.
     *
     * @return the button
     */
    Button always() {
        return always;
    }

    private void asking(boolean now) {
        load.setDisable(now);
        always.setDisable(now);
    }

    private void twoForms(boolean two) {
        forms.setVisible(two);
        forms.setManaged(two);
        bar();
    }

    /** Shows the buttons that fit the message, and the bar when anything is on it. */
    private void bar() {
        boolean offer = kourier != null && pictures.answered() && pictures.notLoaded() && !plain.isSelected();
        boolean name = offer && pictures.proven() && !pictures.safe() && !pictures.sender().isEmpty();
        load.setVisible(offer);
        load.setManaged(offer);
        always.setVisible(name);
        always.setManaged(name);
        always.setTooltip(name ? new Tooltip("Adds " + pictures.sender() + " to the safe senders. The station then"
                + " loads the pictures of this sender's messages when they arrive, and not when you read them.")
                : null);
        bar.setVisible(offer || forms.isVisible());
        bar.setManaged(offer || forms.isVisible());
    }

    private void draw() {
        if (kourier == null) {
            return;
        }
        Map<String, MessageModel.Drawn> drawn = new HashMap<>();
        Message message = kourier.message().orElse(null);
        if (message != null && !plain.isSelected()) {
            for (Message.Slot slot : message.pictures()) {
                Pictures.Shown shown = pictures.shown().get(slot.id());
                if (shown != null) {
                    drawn.put(slot.id(), new MessageModel.Drawn(shown.image(), wanted(slot, shown)));
                }
            }
        }
        bar();
        List<MessageLines.Line> lines = MessageLines.of(kourier, form(), zone, pictures);
        if (shownKourier == kourier && shownForm == form() && drawn.isEmpty() && shownPictures == 0
                && lines.equals(model.lines())) {
            // Nothing a person sees has changed: the place they are reading at is left alone.
            return;
        }
        shownKourier = kourier;
        shownForm = form();
        shownPictures = drawn.size();
        set(new MessageModel(lines, drawn, area.widthProperty()));
    }

    /** The width a picture is drawn at when there is room: the declared one, or the file's own. */
    private static double wanted(Message.Slot slot, Pictures.Shown shown) {
        if (slot.width() > 0) {
            return slot.width();
        }
        if (slot.height() > 0 && shown.height() > 0) {
            return Math.max(1, (double) shown.width() * slot.height() / shown.height());
        }
        return shown.width();
    }

    private void set(MessageModel next) {
        menu.hide();
        goesTo.setText("");
        area.clearSelection();
        model = next;
        area.setModel(next);
    }

    /** The link under the pointer: only where the pointer is on the link's own letters. */
    private Optional<String> linkAt(MouseEvent event) {
        Node under = event.getPickResult() == null ? null : event.getPickResult().getIntersectedNode();
        if (!(under instanceof Text) && !(under instanceof ImageView)) {
            return Optional.empty();
        }
        TextPos at = area.getTextPosition(event.getScreenX(), event.getScreenY());
        return at == null ? Optional.empty() : model.linkAt(at.index(), at.charIndex());
    }

    private void point(Optional<String> link, MouseEvent event) {
        goesTo.setText(link.map(MessagePane::destination).orElse(""));
        if (event.getPickResult().getIntersectedNode() instanceof Text text) {
            text.setCursor(link.isPresent() ? Cursor.HAND : null);
        }
    }

    /**
     * Where a link goes, in words.
     *
     * @param link the link's address
     * @return the words shown under the message
     */
    static String destination(String link) {
        return mail(link).map(address -> "Writes to " + address).orElse("Goes to " + link);
    }

    private static Optional<String> mail(String link) {
        if (!link.toLowerCase(Locale.ROOT).startsWith("mailto:")) {
            return Optional.empty();
        }
        String address = link.substring(7);
        int query = address.indexOf('?');
        return Optional.of(query < 0 ? address : address.substring(0, query));
    }

    /**
     * Offers what can be done at a place in the message: with a link, to open or copy it; always, to
     * copy what is selected and to select everything.
     */
    private void offer(Optional<String> link, double screenX, double screenY) {
        menu.getItems().clear();
        if (link.isPresent()) {
            String address = link.get();
            MenuItem where = new MenuItem(mail(address).map(to -> "Writes to " + to).orElse("Goes to " + host(address)));
            where.setDisable(true);
            menu.getItems().add(where);
            Optional<String> mail = mail(address);
            if (mail.isEmpty()) {
                MenuItem browse = new MenuItem("Open Link in Browser");
                browse.setOnAction(event -> follow(address));
                menu.getItems().add(browse);
            }
            MenuItem copy = new MenuItem(mail.isPresent() ? "Copy Mail Address" : "Copy Link Address");
            copy.setOnAction(event -> copy(mail.orElse(address)));
            menu.getItems().addAll(copy, new SeparatorMenuItem());
        }
        MenuItem copy = new MenuItem("Copy");
        copy.setDisable(area.getSelection() == null || area.getSelection().isCollapsed());
        copy.setOnAction(event -> area.copy());
        MenuItem all = new MenuItem("Select All");
        all.setOnAction(event -> area.selectAll());
        menu.getItems().addAll(copy, all);
        menu.show(area, screenX, screenY);
    }

    /** The site a web address goes to: what a person judges a link by. */
    private static String host(String link) {
        String rest = link.substring(link.indexOf("//") + 2);
        int end = rest.length();
        for (char stop : new char[] {'/', '?', '#'}) {
            int at = rest.indexOf(stop);
            end = at >= 0 && at < end ? at : end;
        }
        String host = rest.substring(0, end);
        return host.substring(host.lastIndexOf('@') + 1);
    }

    /**
     * Opens a link's address in the browser. Only a web address is ever opened.
     *
     * @param link the address
     */
    void follow(String link) {
        String lower = link.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return;
        }
        try {
            open.accept(new URI(link));
        } catch (java.net.URISyntaxException e) {
            goesTo.setText("This link's address cannot be opened as it is written. Copy it instead.");
        }
    }

    private static void copy(String text) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }
}
