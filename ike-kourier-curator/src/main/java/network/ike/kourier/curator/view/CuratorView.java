package network.ike.kourier.curator.view;

import network.ike.desktop.StandardMenus;
import network.ike.kourier.plugin.KourierPluginContext;
import network.ike.kourier.plugin.StationAddress;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.net.URI;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The curator's view of one station at a time: the kouriers waiting for a person's decision, the
 * message of the one chosen as a person reads it, and what each service recommends, with the
 * decisions a person may make. The station's command does the work, on a background thread; the view never blocks the
 * JavaFX thread.
 */
public final class CuratorView extends BorderPane {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH);

    private final KourierPluginContext context;
    private final CuratorClient client;
    private final ZoneId zone;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "curator-view");
        thread.setDaemon(true);
        return thread;
    });

    private final ComboBox<StationAddress> stations = new ComboBox<>();
    private final Button refresh = new Button("Refresh");
    private final Label status = new Label();
    /** What the list of waiting kouriers says while it is empty: why it is empty. */
    private final Label nothing = new Label();
    private final ListView<Desk.Waiting> waiting = new ListView<>();
    private final MessagePane message;
    private final VBox suggestions = new VBox(8);
    private final ComboBox<Desk.Disposition> choice = new ComboBox<>();
    private final Button choose = new Button("Choose");
    private final Button dismiss = new Button("Dismiss the recommendations…");
    private Desk desk;
    /** What the last decision did, said before the count when the station has been read again. */
    private String done;

    /**
     * Builds the view and reads the first station.
     *
     * @param context what the host gives: the stations a person may decide for, the one shown first
     *                first, read again at each Refresh
     * @param client  what runs the stations' commands
     * @param zone    the time zone times are shown in
     */
    public CuratorView(KourierPluginContext context, CuratorClient client, ZoneId zone) {
        this(context, client, zone, StandardMenus::open);
    }

    /**
     * Builds the view and reads the first station.
     *
     * @param context what the host gives
     * @param client  what runs the stations' commands
     * @param zone    the time zone times are shown in
     * @param open    what opens a link of a message in the browser, when a person asks for it
     */
    CuratorView(KourierPluginContext context, CuratorClient client, ZoneId zone, Consumer<URI> open) {
        this.context = Objects.requireNonNull(context, "context");
        this.client = Objects.requireNonNull(client, "client");
        this.message = new MessagePane(open);
        this.message.onPictures(() -> loadPictures(null), this::loadPictures);
        List<StationAddress> stationList = context.stations();
        this.zone = Objects.requireNonNull(zone, "zone");
        getStyleClass().add("curator-view");
        status.getStyleClass().add("curator-status");

        stations.getItems().setAll(stationList);
        stations.setConverter(new StringConverter<>() {
            @Override
            public String toString(StationAddress station) {
                return station == null ? "" : station.label();
            }

            @Override
            public StationAddress fromString(String text) {
                return null;
            }
        });
        stations.setOnAction(event -> reload());
        refresh.setOnAction(event -> refresh());
        Label at = new Label("Curator at");
        HBox top = new HBox(8, at, stations, refresh, status);
        top.setAlignment(Pos.CENTER_LEFT);
        top.setPadding(new Insets(8));
        HBox.setHgrow(status, Priority.ALWAYS);
        setTop(top);

        waiting.getStyleClass().add("curator-waiting");
        nothing.getStyleClass().add("curator-nothing");
        waiting.setPlaceholder(nothing);
        waiting.setCellFactory(list -> new WaitingCell());
        waiting.getSelectionModel().selectedItemProperty().addListener((property, before, after) -> show(after));
        waiting.setPrefWidth(320);

        VBox.setVgrow(message, Priority.ALWAYS);
        VBox reading = new VBox(message);
        reading.setPadding(new Insets(8));

        choice.setConverter(new StringConverter<>() {
            @Override
            public String toString(Desk.Disposition disposition) {
                return disposition == null ? "" : disposition.name();
            }

            @Override
            public Desk.Disposition fromString(String text) {
                return null;
            }
        });
        choice.setPromptText("Another disposition");
        choose.setOnAction(event -> chooseDisposition());
        dismiss.setOnAction(event -> dismissAll());
        HBox other = new HBox(8, choice, choose, spacer(), dismiss);
        other.setAlignment(Pos.CENTER_LEFT);
        Label recommended = new Label("What the services recommend");
        recommended.setStyle("-fx-font-weight: bold;");
        // The cards scroll; the heading and the other decisions stay in sight however many there are.
        ScrollPane cards = new ScrollPane(suggestions);
        cards.setFitToWidth(true);
        VBox deciding = new VBox(8, recommended, cards, other);
        VBox.setVgrow(cards, Priority.ALWAYS);
        deciding.setPadding(new Insets(8));

        SplitPane right = new SplitPane(reading, deciding);
        right.setOrientation(Orientation.VERTICAL);
        right.setDividerPositions(0.6);
        SplitPane body = new SplitPane(waiting, right);
        body.setDividerPositions(0.3);
        setCenter(body);

        show(null);
        if (!stationList.isEmpty()) {
            stations.getSelectionModel().selectFirst();
            reload();
        } else {
            status.setText("No station is on this Mac, and none of a fleet is known. Add stations in the Kourier "
                    + "Dashboard.");
            nothing.setText("No station to read.");
        }
    }

    /** Reads the host's stations again, keeping the chosen one when it is still there. */
    private void readStations() {
        StationAddress chosen = stations.getValue();
        List<StationAddress> now = context.stations();
        if (now.equals(stations.getItems())) {
            return;
        }
        stations.getItems().setAll(now);
        if (chosen != null && now.contains(chosen)) {
            stations.getSelectionModel().select(chosen);
        } else if (!now.isEmpty()) {
            stations.getSelectionModel().selectFirst();
        }
    }

    /** Reads the fleet's stations again and then the chosen station: what Refresh does. */
    public void refresh() {
        readStations();
        reload();
    }

    /** Stops the view's background thread. */
    public void close() {
        worker.shutdownNow();
    }

    /** Reads the chosen station again. */
    public void reload() {
        StationAddress station = stations.getValue();
        if (station == null) {
            return;
        }
        String chosen = Optional.ofNullable(waiting.getSelectionModel().getSelectedItem())
                .map(Desk.Waiting::kourier).orElse(null);
        busy("Reading " + station.label() + "…");
        worker.execute(() -> {
            try {
                Desk read = client.waiting(station);
                Platform.runLater(() -> showDesk(station, read, chosen));
            } catch (CuratorException e) {
                Platform.runLater(() -> failed(station, e.getMessage()));
            }
        });
    }

    private void showDesk(StationAddress station, Desk read, String chosen) {
        if (!station.equals(stations.getValue())) {
            return;
        }
        desk = read;
        refresh.setDisable(false);
        choice.getItems().setAll(read.dispositions());
        waiting.getItems().setAll(read.waiting());
        nothing.setText("Nothing waits for the curator.");
        status.setText((done == null ? "" : done + " ") + (read.waiting().size() == 1
                ? "1 kourier waits for the curator." : read.waiting().size() + " kouriers wait for the curator."));
        done = null;
        int index = 0;
        for (int i = 0; i < read.waiting().size(); i++) {
            if (read.waiting().get(i).kourier().equals(chosen)) {
                index = i;
            }
        }
        if (read.waiting().isEmpty()) {
            show(null);
        } else {
            waiting.getSelectionModel().select(index);
        }
    }

    private void failed(StationAddress station, String why) {
        if (!station.equals(stations.getValue())) {
            return;
        }
        desk = null;
        refresh.setDisable(false);
        waiting.getItems().clear();
        nothing.setText(station.label() + " could not be read.");
        show(null);
        status.setText("Could not read " + station.label() + ".");
        message.say(why);
    }

    private void busy(String what) {
        refresh.setDisable(true);
        status.setText(what);
    }

    private void show(Desk.Waiting kourier) {
        suggestions.getChildren().clear();
        boolean none = kourier == null;
        choice.setDisable(none);
        choose.setDisable(none);
        dismiss.setDisable(none || kourier.suggestions().isEmpty());
        if (none) {
            message.clear();
            return;
        }
        message.show(kourier, zone);
        askPictures(kourier, false, null);
        if (kourier.suggestions().isEmpty()) {
            suggestions.getChildren().add(new Label("No recommendation stands. Choose a disposition below."));
        }
        for (Desk.Suggestion suggestion : kourier.suggestions()) {
            suggestions.getChildren().add(card(kourier, suggestion));
        }
    }

    /**
     * The person asked for the pictures of the message that is shown.
     *
     * @param safe the sender to name as safe first, or null to load this message's pictures only
     */
    private void loadPictures(String safe) {
        Desk.Waiting kourier = waiting.getSelectionModel().getSelectedItem();
        if (kourier != null) {
            askPictures(kourier, true, safe);
        }
    }

    /**
     * Asks the station for a message's pictures, away from the application thread, and gives them to
     * the pane if the message is still the one shown.
     *
     * @param kourier the waiting kourier
     * @param load    whether the station is to ask the servers for the pictures now
     * @param safe    the sender to name as safe first, or null
     */
    private void askPictures(Desk.Waiting kourier, boolean load, String safe) {
        StationAddress station = stations.getValue();
        if (station == null || kourier.message().isEmpty() || kourier.message().get().pictures().isEmpty()) {
            return;
        }
        worker.execute(() -> {
            try {
                if (safe != null && !safe.isBlank()) {
                    client.safeSender(station, safe);
                }
                Pictures pictures = Pictures.parse(client.pictures(station, kourier.kourier(), load));
                Platform.runLater(() -> {
                    if (waiting.getSelectionModel().getSelectedItem() == kourier) {
                        message.pictures(pictures);
                    }
                });
            } catch (CuratorException | RuntimeException e) {
                Platform.runLater(() -> {
                    if (waiting.getSelectionModel().getSelectedItem() == kourier) {
                        message.picturesFailed();
                        status.setText("The pictures could not be read: " + e.getMessage());
                    }
                });
            }
        });
    }

    private Region card(Desk.Waiting kourier, Desk.Suggestion suggestion) {
        Label what = new Label(suggestion.dispositionName());
        what.setStyle("-fx-font-weight: bold;");
        String who = suggestion.byCurator() ? "your own choice" : suggestion.serviceName();
        String score = suggestion.probability().isPresent()
                ? ", " + Math.round(suggestion.probability().getAsDouble() * 100) + "% likely" : "";
        Label by = new Label(who + score);
        Label grounds = new Label(suggestion.grounds());
        grounds.setWrapText(true);
        grounds.setManaged(!suggestion.grounds().isBlank());
        grounds.setVisible(!suggestion.grounds().isBlank());
        Button accept = new Button("Accept");
        accept.setOnAction(event -> decide(kourier, List.of("accept", suggestion.recommendation()), "",
                "Accepted: " + suggestion.dispositionName() + "."));
        Button again = new Button("Ask again…");
        again.setDisable(suggestion.byCurator());
        again.setOnAction(event -> askAgain(kourier, suggestion));
        HBox buttons = new HBox(8, accept, again);
        VBox card = new VBox(4, new HBox(8, what, by), grounds, buttons);
        card.setPadding(new Insets(8));
        card.setStyle("-fx-border-color: -fx-box-border; -fx-border-radius: 4; -fx-background-radius: 4;"
                + " -fx-background-color: -fx-control-inner-background;");
        return card;
    }

    private void chooseDisposition() {
        Desk.Waiting kourier = waiting.getSelectionModel().getSelectedItem();
        Desk.Disposition disposition = choice.getValue();
        if (kourier == null || disposition == null) {
            status.setText("Choose a disposition first.");
            return;
        }
        decide(kourier, List.of("choose", disposition.key()), "",
                "Chose " + disposition.name() + ". It comes back first, for you to accept.");
    }

    private void dismissAll() {
        Desk.Waiting kourier = waiting.getSelectionModel().getSelectedItem();
        if (kourier == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, "Every recommendation on \"" + kourier.subject()
                + "\" is withdrawn, and the thread closes without a disposition. Nothing is done to the message.",
                ButtonType.CANCEL, ButtonType.OK);
        confirm.setHeaderText("Dismiss the recommendations?");
        confirm.initOwner(getScene() == null ? null : getScene().getWindow());
        if (confirm.showAndWait().filter(ButtonType.OK::equals).isPresent()) {
            decide(kourier, List.of("dismiss"), "", "Dismissed.");
        }
    }

    private void askAgain(Desk.Waiting kourier, Desk.Suggestion suggestion) {
        TextInputDialog ask = new TextInputDialog();
        ask.setHeaderText("Why is \"" + suggestion.dispositionName() + "\" not right?");
        ask.setContentText("Your reason:");
        ask.initOwner(getScene() == null ? null : getScene().getWindow());
        Optional<String> reason = ask.showAndWait().map(String::strip).filter(text -> !text.isEmpty());
        reason.ifPresent(text -> decide(kourier, List.of("ask-again", suggestion.recommendation()), text,
                "Asked the services again."));
    }

    private void decide(Desk.Waiting kourier, List<String> decision, String reason, String done) {
        StationAddress station = stations.getValue();
        if (station == null || desk == null) {
            return;
        }
        busy("Recording the decision…");
        worker.execute(() -> {
            try {
                client.decide(station, kourier.kourier(), decision, reason);
                Platform.runLater(() -> {
                    this.done = done + " The station takes it up on its next pass.";
                    reload();
                });
            } catch (CuratorException e) {
                Platform.runLater(() -> {
                    refresh.setDisable(false);
                    status.setText("The decision was not recorded: " + e.getMessage());
                });
            }
        });
    }

    private static Region spacer() {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        return spacer;
    }

    /** A waiting kourier in the list: its subject, then its sender and when it came. */
    private final class WaitingCell extends ListCell<Desk.Waiting> {

        @Override
        protected void updateItem(Desk.Waiting item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setText(null);
                setGraphic(null);
                return;
            }
            Label subject = new Label(item.subject().isBlank() ? "(no subject)" : item.subject());
            subject.setStyle("-fx-font-weight: bold;");
            Label line = new Label(item.sender() + " · " + WHEN.format(item.received().atZone(zone)));
            setText(null);
            setGraphic(new VBox(2, subject, line));
        }
    }
}
