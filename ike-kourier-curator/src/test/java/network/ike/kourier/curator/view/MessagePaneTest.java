package network.ike.kourier.curator.view;

import java.util.Base64;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;
import javafx.scene.image.ImageView;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import network.ike.kourier.station.app.TestAgent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pane a message is read in, in a window on a screen that exists only in memory. Pictures of it
 * are left in {@code target/curator-message-*.png}.
 */
class MessagePaneTest {

    private static final ZoneId ZONE = ZoneId.of("America/Los_Angeles");

    @TempDir
    Path folder;

    private final List<URI> opened = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void startHeadless() throws Exception {
        Fx.start();
    }

    private MessagePane shown() throws Exception {
        MessagePane pane = Fx.on(() -> {
            MessagePane made = new MessagePane(opened::add);
            Stage stage = new Stage();
            stage.setScene(new Scene(made, 760, 640));
            stage.show();
            return made;
        });
        Fx.settle();
        return pane;
    }

    /** The drawn text node that holds some words. */
    private static Text drawn(MessagePane pane, String words) {
        Text found = drawn(pane.area(), words);
        if (found == null) {
            throw new AssertionError("Nothing drawn reads \"" + words + "\"");
        }
        return found;
    }

    private static Text drawn(Node node, String words) {
        if (node instanceof Text text && text.getText().contains(words)) {
            return text;
        }
        if (node instanceof javafx.scene.Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                Text found = drawn(child, words);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** A mouse event on the middle of a drawn text node, as the pointer there would give. */
    private static void mouse(Text on, javafx.event.EventType<MouseEvent> type) {
        Bounds local = on.getBoundsInLocal();
        double x = local.getMinX() + Math.min(12, local.getWidth() / 2);
        double y = local.getMinY() + local.getHeight() / 2;
        javafx.geometry.Point2D screen = on.localToScreen(x, y);
        Event.fireEvent(on, new MouseEvent(type, x, y, screen.getX(), screen.getY(), MouseButton.PRIMARY,
                type == MouseEvent.MOUSE_CLICKED ? 1 : 0, false, false, false, false, false, false, false, true, false,
                true, new PickResult(on, x, y)));
    }

    /** A request for the menu at a drawn text node, as a secondary click there would give. */
    private static void menuRequest(Text on) {
        Bounds local = on.getBoundsInLocal();
        double x = local.getMinX() + Math.min(12, local.getWidth() / 2);
        double y = local.getMinY() + local.getHeight() / 2;
        javafx.geometry.Point2D screen = on.localToScreen(x, y);
        Event.fireEvent(on, new ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED, x, y, screen.getX(),
                screen.getY(), false, new PickResult(on, x, y)));
    }

    private static List<String> offered(MessagePane pane) {
        List<String> items = new ArrayList<>();
        for (MenuItem item : pane.menu().getItems()) {
            items.add(item instanceof SeparatorMenuItem ? "-" : item.getText() + (item.isDisable() ? " (off)" : ""));
        }
        return items;
    }

    private static String goesTo(MessagePane pane) {
        return ((Label) pane.lookup(".curator-goes-to")).getText();
    }

    @Test
    void aMessageIsDrawnAsSelectableTextAndItsTwoFormsAreOffered() throws Exception {
        Desk desk = new TestStation(folder).waiting(TestAgent.INFORMATION, TestAgent.APPROVAL);
        MessagePane pane = shown();
        Fx.run(() -> pane.show(TestStation.of(desk, TestAgent.INFORMATION), ZONE));
        Fx.settle();

        assertTrue(Fx.on(pane::offersForms));
        assertEquals(MessageLines.Form.FORMATTED, Fx.on(pane::form));
        String designed = Fx.on(pane::text);
        assertTrue(designed.startsWith("FYI: minutes of Tuesday's meeting\nFrom  Lee Example <lee@example.org>\n"),
                designed);
        assertTrue(designed.contains("\nBudget letter  ·  Dana  ·  12 January\n"), designed);
        // What is drawn is the model's text, a paragraph to a line, and all of it can be selected.
        assertEquals(designed.lines().count(), (long) Fx.on(() -> pane.area().getParagraphCount()));
        assertEquals("Minutes of Tuesday's meeting", Fx.on(() -> pane.area().getPlainText(9)));
        Fx.run(() -> pane.area().selectAll());
        assertFalse(Fx.on(() -> pane.area().getSelection().isCollapsed()));
        assertEquals(0, Fx.on(() -> pane.area().getSelection().getMin().index()));
        Fx.snapshot(Fx.on(pane::getScene), Path.of("target", "curator-message-selected.png"));
        Fx.run(() -> pane.area().clearSelection());
        Fx.settle();
        Fx.snapshot(Fx.on(pane::getScene), Path.of("target", "curator-message-designed.png"));

        Fx.run(() -> pane.form(MessageLines.Form.PLAIN));
        Fx.settle();
        String plain = Fx.on(pane::text);
        assertTrue(plain.contains("\nBudget letter - Dana - 12 January\n"), plain);
        assertTrue(plain.startsWith("FYI: minutes of Tuesday's meeting\nFrom  Lee Example <lee@example.org>\n"), plain);
        Fx.snapshot(Fx.on(pane::getScene), Path.of("target", "curator-message-plain.png"));

        // Another message starts in its designed form, and one of a single form offers no choice.
        Fx.run(() -> pane.show(TestStation.of(desk, TestAgent.APPROVAL), ZONE));
        assertFalse(Fx.on(pane::offersForms));
        assertEquals(MessageLines.Form.FORMATTED, Fx.on(pane::form));
        assertTrue(Fx.on(pane::text).endsWith("An invented message, written by the kourier station to try itself out."));
        Fx.run(pane::clear);
        assertEquals("", Fx.on(pane::text));
    }

    @Test
    void pointingAtALinkShowsWhereItGoesAndClickingItOffersToOpenIt() throws Exception {
        Desk desk = new TestStation(folder).waiting(TestAgent.JUNK);
        MessagePane pane = shown();
        Fx.run(() -> pane.show(TestStation.of(desk, TestAgent.JUNK), ZONE));
        Fx.settle();
        Fx.snapshot(Fx.on(pane::getScene), Path.of("target", "curator-message-junk.png"));
        String claim = "https://prizes.example.net/claim?winner=0123456789abcdef0123456789abcdef0123456789abcdef";

        assertEquals("", Fx.on(() -> goesTo(pane)));
        Fx.run(() -> mouse(drawn(pane, "www.example.com"), MouseEvent.MOUSE_MOVED));
        assertEquals("Goes to " + claim, Fx.on(() -> goesTo(pane)));
        Fx.run(() -> mouse(drawn(pane, "Your address was drawn"), MouseEvent.MOUSE_MOVED));
        assertEquals("", Fx.on(() -> goesTo(pane)));
        Fx.run(() -> mouse(drawn(pane, "help@example.com"), MouseEvent.MOUSE_MOVED));
        assertEquals("Writes to claims@prizes.example.net", Fx.on(() -> goesTo(pane)));

        // Nothing is opened by reading, pointing or selecting; only by asking.
        assertEquals(List.of(), opened);
        Fx.run(() -> mouse(drawn(pane, "www.example.com"), MouseEvent.MOUSE_CLICKED));
        List<String> offered = Fx.on(() -> offered(pane));
        assertEquals(List.of("Goes to prizes.example.net (off)", "Open Link in Browser", "Copy Link Address", "-", "Copy (off)", "Select All"), offered);
        assertEquals(List.of(), opened);
        Fx.run(() -> pane.menu().getItems().get(1).fire());
        assertEquals(List.of(URI.create(claim)), opened);

        // A click on words that are no link offers nothing, and a mail address is copied, never opened.
        Fx.run(() -> {
            pane.menu().hide();
            pane.menu().getItems().clear();
            mouse(drawn(pane, "Your address was drawn"), MouseEvent.MOUSE_CLICKED);
        });
        assertEquals(0, (int) Fx.on(() -> pane.menu().getItems().size()));
        Fx.run(() -> mouse(drawn(pane, "help@example.com"), MouseEvent.MOUSE_CLICKED));
        assertEquals("Copy Mail Address", Fx.on(() -> pane.menu().getItems().get(1).getText()));
        // The menu a secondary click asks for: copying and selecting anywhere, and the link's own
        // commands on a link.
        Fx.run(() -> {
            pane.menu().hide();
            menuRequest(drawn(pane, "Your address was drawn"));
        });
        assertEquals(List.of("Copy (off)", "Select All"), Fx.on(() -> offered(pane)));
        Fx.run(() -> pane.menu().getItems().get(1).fire());
        assertFalse(Fx.on(() -> pane.area().getSelection().isCollapsed()));
        Fx.run(() -> {
            pane.menu().hide();
            menuRequest(drawn(pane, "[Picture]"));
        });
        assertEquals(List.of("Goes to prizes.example.net (off)", "Open Link in Browser", "Copy Link Address", "-", "Copy",
                "Select All"), Fx.on(() -> offered(pane)));

        // A pane that leaves its window with text selected is laid out again without failing.
        Scene scene = Fx.on(pane::getScene);
        Fx.run(() -> {
            pane.menu().hide();
            scene.setRoot(new javafx.scene.layout.StackPane());
            new Scene(pane, 500, 400);
            pane.applyCss();
            pane.layout();
        });
        assertTrue(Fx.on(() -> pane.area().getSelection() == null || pane.area().getSelection().isCollapsed()));

        Fx.run(() -> {
            pane.follow("mailto:claims@prizes.example.net");
            pane.follow("file:///etc/hosts");
        });
        assertEquals(1, opened.size());
    }

    private static List<ImageView> pictures(Node node, List<ImageView> found) {
        if (node instanceof ImageView view) {
            found.add(view);
        }
        if (node instanceof javafx.scene.Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                pictures(child, found);
            }
        }
        return found;
    }

    private static List<ImageView> pictures(MessagePane pane) {
        return pictures(pane.area(), new ArrayList<>());
    }

    /** A mouse event on the middle of a drawn picture, as the pointer there would give. */
    private static void mouse(ImageView on, javafx.event.EventType<MouseEvent> type) {
        Bounds local = on.getBoundsInLocal();
        double x = local.getMinX() + local.getWidth() / 2;
        double y = local.getMinY() + local.getHeight() / 2;
        javafx.geometry.Point2D screen = on.localToScreen(x, y);
        Event.fireEvent(on, new MouseEvent(type, x, y, screen.getX(), screen.getY(), MouseButton.PRIMARY,
                type == MouseEvent.MOUSE_CLICKED ? 1 : 0, false, false, false, false, false, false, false, true, false,
                true, new PickResult(on, x, y)));
    }

    /** The station's answer as it would be had it asked the server and got the chart. */
    private static String loaded(String answer) {
        ObjectNode root = (ObjectNode) JsonMapper.builder().build().readTree(answer);
        root.put("remote", "loaded");
        for (JsonNode one : root.get("pictures")) {
            if (one.get("id").asString().equals("p2")) {
                ObjectNode chart = (ObjectNode) one;
                chart.put("state", "shown");
                chart.put("type", "image/png");
                chart.put("width", 640);
                chart.put("height", 240);
                chart.put("data", Base64.getEncoder().encodeToString(Png.of(640, 240, 0x2E7D32)));
            }
        }
        return root.toString();
    }

    @Test
    void picturesTheStationGivesAreDrawnInTheirLinesAndTheOthersAreOfferedNotFetched() throws Exception {
        TestStation station = new TestStation(folder);
        Desk desk = station.waiting(TestAgent.INFORMATION, TestAgent.APPROVAL, TestAgent.CRITICAL);
        Desk.Waiting kourier = TestStation.of(desk, TestAgent.INFORMATION);
        String answer = station.pictures(kourier);
        MessagePane pane = shown();
        List<String> asked = new CopyOnWriteArrayList<>();
        Fx.run(() -> {
            pane.onPictures(() -> asked.add("load"), sender -> asked.add("always " + sender));
            pane.show(kourier, ZONE);
        });
        Fx.settle();
        // Until the station answers, a picture is its description, and nothing is offered.
        assertEquals(0, Fx.on(() -> pictures(pane).size()));
        assertTrue(Fx.on(pane::text).contains("\n[Picture: Example Works]\n"));
        assertFalse(Fx.on(() -> pane.load().isVisible()));

        Pictures given = Pictures.parse(answer);
        Fx.run(() -> pane.pictures(given));
        Fx.settle();

        // The logo the message carries is drawn at the width the message declares for it.
        List<ImageView> drawn = Fx.on(() -> pictures(pane));
        assertEquals(1, drawn.size());
        assertEquals(140.0, Fx.on(() -> drawn.getFirst().getBoundsInLocal().getWidth()), 0.5);
        assertEquals(40.0, Fx.on(() -> drawn.getFirst().getBoundsInLocal().getHeight()), 0.5);
        assertEquals("Example Works", Fx.on(() -> drawn.getFirst().getAccessibleText()));
        String text = Fx.on(pane::text);
        assertTrue(text.contains("\n1 picture is not loaded. 1 tracking picture was blocked.\n"), text);
        assertTrue(text.contains("\n[Picture: Attendance this year]\n"), text);
        assertFalse(text.contains("[Picture: Example Works]"), text);
        // The sender is proven and not yet named as safe, so both ways of loading are offered.
        assertTrue(Fx.on(() -> pane.load().isVisible()));
        assertTrue(Fx.on(() -> pane.always().isVisible()));
        assertTrue(Fx.on(() -> pane.always().getTooltip().getText()).startsWith("Adds lee@example.org to the safe senders."));
        Fx.snapshot(Fx.on(pane::getScene), Path.of("target", "curator-message-pictures.png"));

        // A linked picture says where it goes, as linked words do.
        Fx.run(() -> mouse(drawn.getFirst(), MouseEvent.MOUSE_MOVED));
        assertEquals("Goes to https://minutes.example.org/", Fx.on(() -> goesTo(pane)));
        Fx.run(() -> mouse(drawn.getFirst(), MouseEvent.MOUSE_CLICKED));
        assertEquals("Goes to minutes.example.org (off)", Fx.on(() -> offered(pane)).getFirst());
        Fx.run(() -> pane.menu().hide());

        // Asking is the person's word: the pane only passes it on, and waits for the answer.
        Fx.run(() -> pane.load().fire());
        assertEquals(List.of("load"), asked);
        assertTrue(Fx.on(() -> pane.load().isDisabled()));
        Fx.run(pane::picturesFailed);
        Fx.run(() -> pane.always().fire());
        assertEquals(List.of("load", "always lee@example.org"), asked);

        Pictures all = Pictures.parse(loaded(answer));
        Fx.run(() -> pane.pictures(all));
        Fx.settle();

        // Loaded, the chart stands where its description stood, at its declared width, and nothing is offered.
        List<ImageView> both = Fx.on(() -> pictures(pane));
        assertEquals(2, both.size());
        assertEquals(320.0, Fx.on(() -> both.get(1).getBoundsInLocal().getWidth()), 0.5);
        assertEquals(120.0, Fx.on(() -> both.get(1).getBoundsInLocal().getHeight()), 0.5);
        String after = Fx.on(pane::text);
        assertTrue(after.contains("\n1 tracking picture was blocked.\n"), after);
        assertFalse(after.contains("[Picture"), after);
        assertFalse(Fx.on(() -> pane.load().isVisible()));
        assertFalse(Fx.on(() -> pane.always().isVisible()));
        Fx.snapshot(Fx.on(pane::getScene), Path.of("target", "curator-message-pictures-loaded.png"));

        // In a narrow window a picture is kept within the pane.
        Fx.run(() -> pane.getScene().getWindow().setWidth(300));
        Fx.settle();
        double paneWidth = Fx.on(pane::getWidth);
        List<ImageView> narrow = Fx.on(() -> pictures(pane));
        assertTrue(Fx.on(() -> narrow.get(1).getBoundsInLocal().getWidth()) <= paneWidth - 40,
                "the chart is " + Fx.on(() -> narrow.get(1).getBoundsInLocal().getWidth()) + " wide in " + paneWidth);
        Fx.snapshot(Fx.on(pane::getScene), Path.of("target", "curator-message-pictures-narrow.png"));

        // The plain form is words only.
        Fx.run(() -> pane.form(MessageLines.Form.PLAIN));
        Fx.settle();
        assertEquals(0, Fx.on(() -> pictures(pane).size()));
    }
}
