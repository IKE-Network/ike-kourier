package network.ike.kourier.dashboard;

import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.SortedList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Separator;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The Kourier Dashboard's window contents, which only show a {@link FleetModel} and pass a
 * person's choices to it. On the left the machines of the fleet as headings, and under each its
 * stations; above, the buttons that act on the fleet, on the chosen machine and on the chosen station,
 * each enabled only when it makes sense; on the right the chosen station's services and kouriers, and
 * below them the chain of the chosen kourier; at the bottom what was last done and the last
 * failure, in full.
 *
 * <p>Nothing of a message is shown but what a station's command answers. Selections and scroll
 * positions are kept when the model changes.
 */
public final class KourierDashboardView {

    /** Answers a question that names a machine or a station, before something that is asked about first. */
    @FunctionalInterface
    public interface Confirmation {

        /**
         * Asks.
         *
         * @param heading the question
         * @param text    what answering yes does
         * @param yes     the words on the button that answers yes
         * @return whether the answer was yes
         */
        boolean confirmed(String heading, String text, String yes);
    }

    /** Asks a person for the station to add. */
    @FunctionalInterface
    public interface StationAsker {

        /**
         * Asks.
         *
         * @param form the form to fill in, with the machines a station can be added to
         * @return the station to add, empty when the person thought better of it
         */
        Optional<AddStationForm.Request> ask(AddStationForm form);
    }

    /**
     * One row of the list on the left: a machine as a heading, or one station of a machine.
     *
     * @param machine the machine, or the machine the station is on
     * @param station    the station's name; null for the machine's own row
     */
    public record FleetRow(Machine machine, String station) {

        /**
         * Whether this is a station's row.
         *
         * @return whether it names a station
         */
        public boolean ofStation() {
            return station != null;
        }

        /**
         * The station this row shows.
         *
         * @return the station
         * @throws IllegalStateException for a machine's own row
         */
        public StationRef ref() {
            if (station == null) {
                throw new IllegalStateException("The row of " + machine.host() + " shows no station");
            }
            return new StationRef(machine, station);
        }
    }

    private static final String MONOSPACED = "-fx-font-family: 'Menlo', 'Monaco', monospace; -fx-font-size: 12px;";
    private static final String BOLD = "-fx-font-weight: bold;";

    private final FleetModel model;
    private final ZoneId zone;
    private final Confirmation confirmation;
    private final StationAsker asker;
    private final DashboardUpdate selfUpdate;
    private final BorderPane root = new BorderPane();
    private final AtomicBoolean updatePending = new AtomicBoolean();
    private final Runnable modelListener = this::updateLater;
    private boolean updating;
    private String chainShownFor;

    final ListView<FleetRow> rows = new ListView<>();
    final Map<FleetAction, Button> fleetButtons = new EnumMap<>(FleetAction.class);
    final Map<StationAction, Button> buttons = new EnumMap<>(StationAction.class);
    final Button addStationHere = new Button("Add a station here…");

    /** The standard test agents, each launched into the chosen station. */
    final MenuButton testAgents = new MenuButton("Launch test agent");
    final Label fleetStatus = new Label();
    final Button updateDashboard = new Button();
    final Label dashboardStatus = new Label();
    final SelectableText heading = SelectableText.of("");
    final SelectableText details = SelectableText.of("");
    final ObservableList<KourierRow> kourierRows = FXCollections.observableArrayList();
    final TableView<KourierRow> kouriers = new TableView<>();
    final TextArea chain = new TextArea();
    final Label installHeading = new Label();
    final TextArea installOutput = new TextArea();
    final VBox installBox = new VBox(4);
    final SelectableText answer = SelectableText.of("");
    final SelectableText failure = SelectableText.of("");

    /**
     * Builds the window's contents over a model. Call it on the JavaFX thread.
     *
     * @param model        what is shown
     * @param zone         the zone times are shown in
     * @param confirmation asks before a station is stopped or removed, or the station software reinstalled
     * @param asker        asks for the station to add
     */
    public KourierDashboardView(FleetModel model, ZoneId zone, Confirmation confirmation, StationAsker asker) {
        this(model, zone, confirmation, asker, null);
    }

    /**
     * Builds the window's contents over a model, with the dashboard's own update. Call it on the
     * JavaFX thread.
     *
     * @param model        what is shown
     * @param zone         the zone times are shown in
     * @param confirmation asks before a station is stopped or removed, the station software reinstalled,
     *                     or the dashboard updated
     * @param asker        asks for the station to add
     * @param selfUpdate   offers a newer dashboard; null for none
     */
    public KourierDashboardView(FleetModel model, ZoneId zone, Confirmation confirmation, StationAsker asker,
                                DashboardUpdate selfUpdate) {
        this.selfUpdate = selfUpdate;
        this.model = Objects.requireNonNull(model, "model");
        this.zone = Objects.requireNonNull(zone, "zone");
        this.confirmation = Objects.requireNonNull(confirmation, "confirmation");
        this.asker = Objects.requireNonNull(asker, "asker");
        root.setTop(toolbar());
        SplitPane right = new SplitPane(stationPane(), chainPane());
        right.setOrientation(Orientation.VERTICAL);
        right.setDividerPositions(0.55);
        SplitPane split = new SplitPane(fleetPane(), right);
        split.setDividerPositions(0.34);
        root.setCenter(split);
        root.setBottom(bottom());
        model.addListener(modelListener);
        if (selfUpdate != null) {
            selfUpdate.addListener(modelListener);
        }
        updateDashboard.setOnAction(event -> updateDashboard());
        rows.getSelectionModel().selectedItemProperty().addListener((observable, was, now) -> {
            if (!updating) {
                choose(now);
                update();
            }
        });
        kouriers.getSelectionModel().selectedItemProperty().addListener((observable, was, now) -> {
            if (!updating) {
                model.chooseKourier(now == null ? null : now.kourier());
                update();
            }
        });
        rows.getItems().setAll(wantedRows());
        FleetRow first = model.chosenStation().map(station -> new FleetRow(station.machine(), station.station()))
                .or(() -> model.chosen().map(machine -> new FleetRow(machine, null)))
                .orElseGet(() -> model.machines().isEmpty() ? null : new FleetRow(model.local(), null));
        if (first != null && rows.getItems().contains(first)) {
            rows.getSelectionModel().select(first);
        }
        update();
    }

    /**
     * The contents, to put in a scene.
     *
     * @return the root
     */
    public Parent root() {
        return root;
    }

    /** Stops showing the model's changes; call it when the window is closed for good. */
    public void dispose() {
        model.removeListener(modelListener);
        if (selfUpdate != null) {
            selfUpdate.removeListener(modelListener);
        }
    }

    /**
     * A confirmation asked in a dialog over a window, with words that can be selected.
     *
     * @param owner answers the window the dialog belongs to
     * @return the confirmation
     */
    public static Confirmation inDialog(Supplier<Window> owner) {
        return (heading, text, yes) -> {
            Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
            alert.setTitle("Kourier Dashboard");
            alert.setHeaderText(heading);
            alert.setContentText(text);
            ButtonType go = new ButtonType(yes, ButtonBar.ButtonData.OK_DONE);
            alert.getButtonTypes().setAll(ButtonType.CANCEL, go);
            Window window = owner.get();
            if (window != null) {
                alert.initOwner(window);
            }
            SelectableText.in(alert);
            Optional<ButtonType> chosen = alert.showAndWait();
            return chosen.isPresent() && chosen.get() == go;
        };
    }

    /**
     * The question asked before an action that is asked about first.
     *
     * @param action  the action
     * @param machine the machine it acts on, or the machine of the station it acts on
     * @param station    the name of the station it acts on; null for an action on a machine
     * @return the question, naming the station and the machine
     */
    public static String question(StationAction action, Machine machine, String station) {
        return switch (action) {
            case STOP -> "Stop station " + station + " on " + machine.host() + "?";
            case REMOVE -> "Remove station " + station + " from " + machine.host() + "?";
            case INSTALL -> "Reinstall the station software on " + machine.host() + "?";
            case REFRESH, START, JOIN, LEAVE, LAUNCH_FAILSAFE, LAUNCH_APPROVAL, LAUNCH_INFORMATION, LAUNCH_JUNK,
                 LAUNCH_CRITICAL -> plain(action.label()) + (station == null ? "" : ": station " + station) + " on "
                    + machine.host() + "?";
        };
    }

    /**
     * What answering yes to {@link #question} does.
     *
     * @param action  the action
     * @param machine the machine it acts on, or the machine of the station it acts on
     * @param station    the name of the station it acts on; null for an action on a machine
     * @return the explanation
     */
    public static String consequence(StationAction action, Machine machine, String station) {
        return switch (action) {
            case STOP -> "The kouriers station " + station + " on " + machine.host() + " holds stay where they are."
                    + " None of them moves on until the station is started again.";
            case REMOVE -> "Station " + station + " on " + machine.host() + " is stopped if it is running and then"
                    + " deleted, with its keys and its kouriers. They are deleted for good and cannot be"
                    + " recovered. The station is taken out of the fleet, and the other stations of the fleet are"
                    + " given the fleet's configuration without it.";
            case INSTALL -> "This builds the station software again from the source on " + machine.host()
                    + " and replaces what is installed there. It can take several minutes. The stations on "
                    + machine.host() + " keep their settings, keys and kouriers.";
            case REFRESH, START, JOIN, LEAVE, LAUNCH_FAILSAFE, LAUNCH_APPROVAL, LAUNCH_INFORMATION, LAUNCH_JUNK,
                 LAUNCH_CRITICAL -> "";
        };
    }

    private static String plain(String label) {
        return label.replace("…", "");
    }

    private Region toolbar() {
        HBox ofFleet = bar(new Label("Fleet"));
        for (FleetAction action : FleetAction.values()) {
            Button button = new Button(action.label());
            button.setOnAction(event -> act(action));
            fleetButtons.put(action, button);
            ofFleet.getChildren().add(button);
        }
        ofFleet.getChildren().add(fleetStatus);
        javafx.scene.layout.Region gap = new javafx.scene.layout.Region();
        HBox.setHgrow(gap, javafx.scene.layout.Priority.ALWAYS);
        ofFleet.getChildren().addAll(gap, dashboardStatus, updateDashboard);

        HBox ofChoice = bar(new Label("Machine"));
        Label ofStation = new Label("Station");
        for (StationAction action : StationAction.values()) {
            if (action.testAgent().isPresent()) {
                MenuItem item = new MenuItem(action.label());
                item.setOnAction(event -> act(action));
                testAgents.getItems().add(item);
                continue;
            }
            Button button = new Button(action.label(MachineState.NOT_INSTALLED));
            button.setOnAction(event -> act(action));
            buttons.put(action, button);
        }
        addStationHere.setOnAction(event -> addStation());
        ofChoice.getChildren().addAll(buttons.get(StationAction.INSTALL), addStationHere, buttons.get(StationAction.REFRESH),
                new Separator(Orientation.VERTICAL), ofStation, buttons.get(StationAction.START),
                buttons.get(StationAction.STOP), buttons.get(StationAction.JOIN), buttons.get(StationAction.LEAVE),
                buttons.get(StationAction.REMOVE), testAgents);
        VBox bars = new VBox(ofFleet, ofChoice);
        bars.setStyle("-fx-border-color: -fx-box-border; -fx-border-width: 0 0 1 0;");
        return bars;
    }

    private static HBox bar(Label title) {
        title.setStyle(BOLD);
        title.setMinWidth(Region.USE_PREF_SIZE);
        HBox bar = new HBox(8, title);
        bar.setPadding(new Insets(6, 10, 6, 10));
        bar.setAlignment(Pos.CENTER_LEFT);
        return bar;
    }

    private Region fleetPane() {
        rows.setCellFactory(list -> new RowCell());
        rows.setPlaceholder(new Label("No machines"));
        VBox.setVgrow(rows, Priority.ALWAYS);
        installOutput.setEditable(false);
        installOutput.setStyle(MONOSPACED);
        installOutput.setPrefRowCount(10);
        installHeading.setStyle(BOLD);
        installBox.getChildren().addAll(installHeading, installOutput);
        installBox.setPadding(new Insets(6, 0, 0, 0));
        installBox.setVisible(false);
        installBox.setManaged(false);
        Label title = new Label("Machines and their stations");
        title.setStyle(BOLD);
        VBox pane = new VBox(4, title, rows, installBox);
        pane.setPadding(new Insets(8, 8, 8, 10));
        pane.setMinWidth(220);
        return pane;
    }

    private Region stationPane() {
        heading.setStyle("-fx-font-weight: bold; -fx-font-size: 14px;");
        TableColumn<KourierRow, String> subject = text("Subject", 240, KourierRow::subject);
        TableColumn<KourierRow, String> sender = text("Sender", 190, KourierRow::sender);
        TableColumn<KourierRow, String> state = text("State", 150, KourierRow::stateWords);
        TableColumn<KourierRow, String> disposition = text("Disposition", 110,
                row -> row.disposition() == null ? "" : row.disposition());
        TableColumn<KourierRow, KourierRow> commits = new TableColumn<>("Commits");
        commits.setPrefWidth(80);
        commits.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue()));
        commits.setComparator(Comparator.comparingInt(KourierRow::commits).thenComparingInt(KourierRow::hopBudget));
        commits.setCellFactory(column -> new TableCell<>() {
            @Override
            protected void updateItem(KourierRow row, boolean empty) {
                super.updateItem(row, empty);
                setText(empty || row == null ? null : row.commitsOfBudget());
            }
        });
        TableColumn<KourierRow, Integer> rounds = new TableColumn<>("Rounds");
        rounds.setPrefWidth(60);
        rounds.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().rounds()));
        TableColumn<KourierRow, Instant> lastChange = new TableColumn<>("Last change");
        lastChange.setPrefWidth(150);
        lastChange.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().lastChange()));
        lastChange.setComparator(Comparator.nullsFirst(Comparator.naturalOrder()));
        lastChange.setCellFactory(column -> new TableCell<>() {
            @Override
            protected void updateItem(Instant instant, boolean empty) {
                super.updateItem(instant, empty);
                setText(empty || instant == null ? null : MachineWords.time(instant, zone));
            }
        });
        kouriers.getColumns().setAll(List.of(subject, sender, state, disposition, commits, rounds, lastChange));
        SortedList<KourierRow> sorted = new SortedList<>(kourierRows);
        sorted.comparatorProperty().bind(kouriers.comparatorProperty());
        kouriers.setItems(sorted);
        kouriers.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        kouriers.setPlaceholder(new Label("No kouriers"));
        VBox.setVgrow(kouriers, Priority.ALWAYS);
        Label title = new Label("Kouriers of the chosen station");
        title.setStyle(BOLD);
        VBox pane = new VBox(6, heading, details, title, kouriers);
        pane.setPadding(new Insets(8, 10, 8, 8));
        return pane;
    }

    private static TableColumn<KourierRow, String> text(String title, double width,
                                                        Function<KourierRow, String> value) {
        TableColumn<KourierRow, String> column = new TableColumn<>(title);
        column.setPrefWidth(width);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        return column;
    }

    private Region chainPane() {
        chain.setEditable(false);
        chain.setStyle(MONOSPACED);
        chain.setPromptText("Choose a kourier to see its chain");
        VBox.setVgrow(chain, Priority.ALWAYS);
        Label title = new Label("Chain of the chosen kourier");
        title.setStyle(BOLD);
        VBox pane = new VBox(4, title, chain);
        pane.setPadding(new Insets(8, 10, 8, 8));
        return pane;
    }

    private Region bottom() {
        failure.setStyle("-fx-text-fill: #b00020;");
        VBox lines = new VBox(2, answer, failure);
        lines.setPadding(new Insets(6, 10, 8, 10));
        lines.setStyle("-fx-border-color: -fx-box-border; -fx-border-width: 1 0 0 0;");
        return lines;
    }

    private void choose(FleetRow row) {
        if (row == null) {
            model.chooseMachine(null);
        } else if (row.ofStation()) {
            model.chooseStation(row.ref());
        } else {
            model.chooseMachine(row.machine());
        }
    }

    /** Asks, then downloads the newer dashboard and restarts into it. */
    private void updateDashboard() {
        if (selfUpdate == null || selfUpdate.underWay().isPresent()) {
            return;
        }
        Optional<SelfUpdate.Release> release = selfUpdate.offered();
        if (release.isEmpty()) {
            return;
        }
        String from = selfUpdate.running().map(SelfUpdate.Running::version).orElse("this version");
        if (confirmation.confirmed("Update the Kourier Dashboard to " + release.get().version() + "?",
                "The dashboard " + release.get().version() + " is downloaded from GitHub, checked against its"
                        + " SHA-256 and by Gatekeeper, and replaces " + from + ". The dashboard then quits and"
                        + " opens again. The stations keep running.", "Update and restart")) {
            selfUpdate.update();
        }
        update();
    }

    private void act(FleetAction action) {
        if (!model.allowed(action)) {
            return;
        }
        switch (action) {
            case CREATE_TEST_FLEET -> model.createTestFleet();
            case APPLY -> model.applyConfiguration();
            case UPDATE_FLEET -> {
                if (confirmation.confirmed("Update every station of the fleet?",
                        "The station software is reinstalled from the synced source on every machine that has it,"
                                + " one machine at a time, and each station that is running there is stopped and"
                                + " started again. A station is not passing kouriers while it restarts.",
                        "Update")) {
                    model.updateFleet();
                }
            }
            case ADD_STATION -> addStation();
        }
        update();
    }

    /** Asks for a station to add, beginning with the chosen machine, and adds it. */
    private void addStation() {
        if (!model.allowed(FleetAction.ADD_STATION)) {
            return;
        }
        FleetRow row = rows.getSelectionModel().getSelectedItem();
        AddStationForm form = new AddStationForm(model.machinesForANewStation(), row == null ? model.local() : row.machine(),
                this::stationNames);
        asker.ask(form).ifPresent(request -> model.addStation(request.machine(), request.name(), request.roles()));
        update();
    }

    private Set<String> stationNames(Machine machine) {
        Set<String> names = new LinkedHashSet<>();
        for (StationStatus status : model.reading(machine).stations()) {
            if (status.station() != null) {
                names.add(status.station());
            }
        }
        return names;
    }

    private void act(StationAction action) {
        FleetRow row = rows.getSelectionModel().getSelectedItem();
        if (row == null) {
            return;
        }
        Machine machine = row.machine();
        MachineState state = model.reading(machine).state();
        String yes = plain(action.label(state));
        if (action == StationAction.REFRESH) {
            model.perform(machine, action);
        } else if (action.ofMachine()) {
            if (row.ofStation() || !model.allowed(machine, action)) {
                return;
            }
            if (action.confirmedOn(state) && !confirmation.confirmed(question(action, machine, null),
                    consequence(action, machine, null), yes)) {
                return;
            }
            model.perform(machine, action);
        } else {
            if (!row.ofStation() || !model.allowed(row.ref(), action)) {
                return;
            }
            if (action.confirmedOn(state) && !confirmation.confirmed(question(action, machine, row.station()),
                    consequence(action, machine, row.station()), action == StationAction.REMOVE ? "Remove" : yes)) {
                return;
            }
            model.perform(row.ref(), action);
        }
        update();
    }

    private void updateLater() {
        if (updatePending.compareAndSet(false, true)) {
            Platform.runLater(() -> {
                updatePending.set(false);
                update();
            });
        }
    }

    /** The rows the model has now: each machine, and under it each of its stations. */
    private List<FleetRow> wantedRows() {
        List<FleetRow> wanted = new ArrayList<>();
        for (Machine machine : model.machines()) {
            wanted.add(new FleetRow(machine, null));
            for (StationStatus status : model.reading(machine).stations()) {
                if (status.station() != null) {
                    wanted.add(new FleetRow(machine, status.station()));
                }
            }
        }
        return wanted;
    }

    /** Shows the model as it is now. Call it on the JavaFX thread. */
    void update() {
        FleetRow row;
        updating = true;
        try {
            List<FleetRow> wanted = wantedRows();
            if (!wanted.equals(List.copyOf(rows.getItems()))) {
                FleetRow was = rows.getSelectionModel().getSelectedItem();
                rows.getItems().setAll(wanted);
                // A station that is gone leaves its machine chosen.
                FleetRow now = was == null || wanted.contains(was) ? was : new FleetRow(was.machine(), null);
                if (now == null) {
                    rows.getSelectionModel().clearSelection();
                } else {
                    rows.getSelectionModel().select(now);
                }
            }
            rows.refresh();
            row = rows.getSelectionModel().getSelectedItem();
        } finally {
            updating = false;
        }
        choose(row);
        updating = true;
        try {
            Machine machine = row == null ? null : row.machine();
            StationRef station = row != null && row.ofStation() ? row.ref() : null;
            MachineState state = machine == null ? MachineState.CHECKING : model.reading(machine).state();
            for (Map.Entry<FleetAction, Button> button : fleetButtons.entrySet()) {
                button.getValue().setDisable(!model.allowed(button.getKey()));
            }
            fleetStatus.setText(model.fleetUnderWay().map(words -> words + "…").orElse(""));
            showDashboardUpdate();
            for (Map.Entry<StationAction, Button> button : buttons.entrySet()) {
                StationAction action = button.getKey();
                button.getValue().setText(action.label(state));
                boolean offered = action == StationAction.REFRESH ? machine != null
                        : action.ofMachine() ? machine != null && station == null && model.allowed(machine, action)
                        : station != null && model.allowed(station, action);
                button.getValue().setDisable(!offered);
            }
            addStationHere.setDisable(machine == null || station != null || state != MachineState.INSTALLED
                    || !model.allowed(FleetAction.ADD_STATION));
            testAgents.setDisable(station == null || !model.allowed(station, StationAction.LAUNCH_APPROVAL));
            showChoice(machine, station);
            showKouriers();
            showChain();
            showInstall(machine);
            List<String> answers = new ArrayList<>();
            List<String> failures = new ArrayList<>();
            add(answers, model.fleetAnswer());
            add(failures, model.fleetFailure());
            if (machine != null) {
                add(answers, model.lastAnswer(machine));
                add(failures, model.failure(machine));
            }
            answer.setText(String.join("\n", answers));
            answer.setVisible(!answers.isEmpty());
            answer.setManaged(!answers.isEmpty());
            failure.setText(String.join("\n", failures));
        } finally {
            updating = false;
        }
    }

    private void showDashboardUpdate() {
        Optional<SelfUpdate.Release> release = selfUpdate == null ? Optional.empty() : selfUpdate.offered();
        Optional<String> underWay = selfUpdate == null ? Optional.empty() : selfUpdate.underWay();
        updateDashboard.setText(release.map(r -> "Update to " + r.version() + " and restart…").orElse(""));
        boolean shown = release.isPresent();
        updateDashboard.setVisible(shown);
        updateDashboard.setManaged(shown);
        updateDashboard.setDisable(underWay.isPresent());
        String status = underWay.map(words -> words + "…")
                .orElse(selfUpdate == null ? "" : selfUpdate.failure());
        dashboardStatus.setText(status);
        dashboardStatus.setVisible(!status.isEmpty());
        dashboardStatus.setManaged(!status.isEmpty());
    }

    private static void add(List<String> lines, String text) {
        if (text != null && !text.isEmpty()) {
            lines.add(text);
        }
    }

    /**
     * What a row of the list says, one line after another; the row's cell shows exactly these.
     *
     * @param row the row
     * @return for a machine its name, its state and "No stations" where it has none; for a station its
     *         name, state, roles and counts, and "not in the fleet" where that applies
     */
    List<String> rowLines(FleetRow row) {
        List<String> lines = new ArrayList<>();
        MachineReading reading = model.reading(row.machine());
        if (!row.ofStation()) {
            lines.add(row.machine().shownName());
            lines.add(MachineWords.machineState(reading) + model.underWay(row.machine())
                    .filter(action -> action.ofMachine()).map(action -> " (" + action.underWay() + "…)").orElse(""));
            if (reading.state() == MachineState.INSTALLED && reading.stations().isEmpty()) {
                lines.add(MachineWords.NO_STATIONS);
            }
            return lines;
        }
        lines.add(row.station());
        Optional<StationStatus> status = reading.station(row.station());
        if (status.isEmpty()) {
            return lines;
        }
        lines.add(stationState(row.ref(), status.get(), reading.state()));
        lines.add(status.get().roles());
        lines.add(MachineWords.counts(status.get()));
        if (!model.inFleet(row.ref())) {
            lines.add(MachineWords.NOT_IN_FLEET);
        }
        return lines;
    }

    private String stationState(StationRef station, StationStatus status, MachineState machine) {
        return MachineWords.stationState(status, machine, zone)
                + model.underWay(station).map(action -> " (" + action.underWay() + "…)").orElse("");
    }

    /**
     * What ssh or the station's command said when a machine could not be read, as a paragraph of its
     * own, or nothing when it said nothing.
     *
     * @param reading the machine's reading
     * @return the paragraph, starting with a blank line, or an empty string
     */
    static String said(MachineReading reading) {
        String failure = reading.failure();
        return failure == null || failure.isBlank() ? "" : "\n\n" + failure.strip();
    }

    private void showChoice(Machine machine, StationRef station) {
        if (machine == null) {
            heading.setText("Nothing chosen");
            details.setText("");
            return;
        }
        MachineReading reading = model.reading(machine);
        Optional<StationStatus> status = station == null ? Optional.empty() : reading.station(station.station());
        if (station == null || status.isEmpty()) {
            heading.setText(MachineWords.machineLine(reading) + model.underWay(machine)
                    .filter(action -> action.ofMachine()).map(action -> " (" + action.underWay() + "…)").orElse(""));
            details.setText(switch (reading.state()) {
                case CHECKING -> "Reading the machine.";
                case UNREACHABLE -> "The machine does not answer. It is tried again every "
                        + FleetModel.UNREACHABLE_RETRY.toSeconds() + " seconds, or when you choose Refresh."
                        + said(reading);
                case NOT_INSTALLED -> "The station software is not installed on this machine. Install builds it"
                        + " from the source on that machine.";
                case FAILED -> "The station software is installed here and did not answer." + said(reading);
                case INSTALLED -> reading.stations().isEmpty()
                        ? "The station software is installed and this machine has no stations yet. Add a station here"
                        + (machine.local() ? ", or create the test fleet." : ".")
                        : "Choose one of this machine's stations to see its services and its kouriers.";
            });
            return;
        }
        heading.setText("Station " + station.station() + " on " + machine.shownName() + ": "
                + stationState(station, status.get(), reading.state()));
        List<String> lines = new ArrayList<>();
        lines.add(MachineWords.counts(status.get()));
        lines.add(model.inFleet(station) ? "In the fleet" : "Not in the fleet");
        lines.addAll(KourierDashboardCommand.details(status.get(), zone));
        details.setText(String.join("\n", lines));
    }

    private void showKouriers() {
        List<KourierRow> listed = model.kouriers();
        String chosen = model.chosenKourier().orElse(null);
        if (!listed.equals(List.copyOf(kourierRows))) {
            kourierRows.setAll(listed);
        }
        KourierRow selected = kouriers.getSelectionModel().getSelectedItem();
        if (chosen == null) {
            if (selected != null) {
                kouriers.getSelectionModel().clearSelection();
            }
            return;
        }
        if (selected != null && selected.kourier().equals(chosen)) {
            return;
        }
        for (KourierRow row : kouriers.getItems()) {
            if (row.kourier().equals(chosen)) {
                kouriers.getSelectionModel().select(row);
                return;
            }
        }
        kouriers.getSelectionModel().clearSelection();
    }

    private void showChain() {
        String text = model.chain();
        String of = model.chosenKourier().orElse(null);
        if (text.equals(chain.getText()) && Objects.equals(of, chainShownFor)) {
            return;
        }
        boolean same = Objects.equals(of, chainShownFor);
        double top = chain.getScrollTop();
        double left = chain.getScrollLeft();
        chain.setText(text);
        chainShownFor = of;
        if (same) {
            chain.setScrollTop(top);
            chain.setScrollLeft(left);
        } else {
            chain.setScrollTop(0);
            chain.setScrollLeft(0);
        }
    }

    private void showInstall(Machine machine) {
        List<String> lines = machine == null ? List.of() : model.installOutput(machine);
        boolean installing = machine != null && model.underWay(machine).filter(StationAction.INSTALL::equals).isPresent();
        boolean shown = installing || !lines.isEmpty();
        installBox.setVisible(shown);
        installBox.setManaged(shown);
        if (!shown) {
            installOutput.clear();
            return;
        }
        installHeading.setText((installing ? "Installing on " : "What the last install printed on ") + machine.host());
        String text = String.join("\n", lines);
        if (!text.equals(installOutput.getText())) {
            installOutput.setText(text);
            installOutput.positionCaret(text.length());
            installOutput.setScrollTop(Double.MAX_VALUE);
        }
    }

    /** One row: a machine as a heading, or one of its stations, indented under it. */
    private final class RowCell extends ListCell<FleetRow> {

        private final VBox box = new VBox(1);

        private RowCell() {
            setPrefWidth(0);
        }

        @Override
        protected void updateItem(FleetRow row, boolean empty) {
            super.updateItem(row, empty);
            if (empty || row == null) {
                setGraphic(null);
                return;
            }
            box.getChildren().clear();
            List<String> lines = rowLines(row);
            for (int index = 0; index < lines.size(); index++) {
                Label line = new Label(lines.get(index));
                line.setWrapText(true);
                if (index == 0) {
                    line.setStyle(BOLD);
                } else if (!row.ofStation() || index >= 2) {
                    line.setStyle("-fx-opacity: 0.75;");
                }
                box.getChildren().add(line);
            }
            box.setPadding(row.ofStation() ? new Insets(2, 0, 2, 18) : new Insets(5, 0, 2, 0));
            setGraphic(box);
        }
    }
}
