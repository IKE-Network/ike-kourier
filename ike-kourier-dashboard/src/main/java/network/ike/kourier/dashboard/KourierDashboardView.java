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
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * The Kourier Dashboard's window contents, which only show a {@link FleetModel} and pass a
 * person's choices to it. On the left the machines of the fleet, each with the state of its node
 * in words; above, the buttons that act on the chosen machine, each enabled only when it makes
 * sense; on the right the chosen machine's stations and kouriers, and below them the chain of the
 * chosen kourier; at the bottom the last failure of the chosen machine, in full.
 *
 * <p>Nothing of a message is shown but what a node's command answers. Selections and scroll
 * positions are kept when the model changes.
 */
public final class KourierDashboardView {

    /** Answers a question that names a machine, before something that is asked about first. */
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

    private static final String MONOSPACED = "-fx-font-family: 'Menlo', 'Monaco', monospace; -fx-font-size: 12px;";

    private final FleetModel model;
    private final ZoneId zone;
    private final Confirmation confirmation;
    private final BorderPane root = new BorderPane();
    private final AtomicBoolean updatePending = new AtomicBoolean();
    private final Runnable modelListener = this::updateLater;
    private boolean updating;
    private String chainShownFor;

    final ListView<Machine> machines = new ListView<>();
    final Map<NodeAction, Button> buttons = new EnumMap<>(NodeAction.class);

    /** The standard test agents, each launched into the chosen machine's node. */
    final MenuButton testAgents = new MenuButton("Launch test agent");
    final CheckBox developerOptions = new CheckBox("Developer options");
    final SelectableText machineHeading = SelectableText.of("");
    final SelectableText machineDetails = SelectableText.of("");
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
     * @param confirmation asks before a node is stopped or reinstalled
     */
    public KourierDashboardView(FleetModel model, ZoneId zone, Confirmation confirmation) {
        this.model = Objects.requireNonNull(model, "model");
        this.zone = Objects.requireNonNull(zone, "zone");
        this.confirmation = Objects.requireNonNull(confirmation, "confirmation");
        root.setTop(toolbar());
        SplitPane right = new SplitPane(machinePane(), chainPane());
        right.setOrientation(Orientation.VERTICAL);
        right.setDividerPositions(0.55);
        SplitPane split = new SplitPane(fleetPane(), right);
        split.setDividerPositions(0.34);
        root.setCenter(split);
        root.setBottom(bottom());
        model.addListener(modelListener);
        machines.getSelectionModel().selectedItemProperty().addListener((observable, was, now) -> {
            if (!updating) {
                model.choose(now);
                update();
            }
        });
        kouriers.getSelectionModel().selectedItemProperty().addListener((observable, was, now) -> {
            if (!updating) {
                model.chooseKourier(now == null ? null : now.kourier());
                update();
            }
        });
        machines.getItems().setAll(model.machines());
        Machine first = model.chosen().orElseGet(() -> model.machines().stream().filter(Machine::local).findFirst()
                .orElse(model.machines().isEmpty() ? null : model.machines().getFirst()));
        if (first != null) {
            machines.getSelectionModel().select(first);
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
     * @param machine the machine it acts on
     * @return the question, naming the machine
     */
    public static String question(NodeAction action, Machine machine) {
        return switch (action) {
            case STOP -> "Stop the node on " + machine.host() + "?";
            case INSTALL -> "Reinstall the node on " + machine.host() + "?";
            case INITIALISE, START, REFRESH, LAUNCH_EXAMPLE, LAUNCH_FAILSAFE, LAUNCH_APPROVAL,
                 LAUNCH_INFORMATION, LAUNCH_JUNK, LAUNCH_CRITICAL ->
                    action.label(NodeState.STOPPED) + " on " + machine.host() + "?";
        };
    }

    /**
     * What answering yes to {@link #question} does.
     *
     * @param action  the action
     * @param machine the machine it acts on
     * @return the explanation
     */
    public static String consequence(NodeAction action, Machine machine) {
        return switch (action) {
            case STOP -> "The kouriers the node on " + machine.host() + " holds stay where they are. None of them"
                    + " moves on until the node is started again.";
            case INSTALL -> "This builds the node again from the source on " + machine.host() + " and replaces the"
                    + " one installed there. It can take several minutes. The node's settings, keys and kouriers"
                    + " are kept.";
            case INITIALISE, START, REFRESH, LAUNCH_EXAMPLE, LAUNCH_FAILSAFE, LAUNCH_APPROVAL,
                 LAUNCH_INFORMATION, LAUNCH_JUNK, LAUNCH_CRITICAL -> "";
        };
    }

    private Region toolbar() {
        HBox bar = new HBox(8);
        bar.setPadding(new Insets(8, 10, 8, 10));
        bar.setAlignment(Pos.CENTER_LEFT);
        for (NodeAction action : NodeAction.values()) {
            if (action.testAgent().isPresent()) {
                MenuItem item = new MenuItem(action.label(NodeState.RUNNING));
                item.setOnAction(event -> act(action));
                testAgents.getItems().add(item);
                continue;
            }
            Button button = new Button(action.label(NodeState.NOT_INSTALLED));
            button.setOnAction(event -> act(action));
            buttons.put(action, button);
            bar.getChildren().add(button);
        }
        Button example = buttons.get(NodeAction.LAUNCH_EXAMPLE);
        example.visibleProperty().bind(developerOptions.selectedProperty());
        example.managedProperty().bind(developerOptions.selectedProperty());
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        bar.getChildren().add(testAgents);
        bar.getChildren().addAll(gap, developerOptions);
        return bar;
    }

    private Region fleetPane() {
        machines.setCellFactory(list -> new MachineCell());
        machines.setPlaceholder(new Label("No machines"));
        VBox.setVgrow(machines, Priority.ALWAYS);
        installOutput.setEditable(false);
        installOutput.setStyle(MONOSPACED);
        installOutput.setPrefRowCount(10);
        installHeading.setStyle("-fx-font-weight: bold;");
        installBox.getChildren().addAll(installHeading, installOutput);
        installBox.setPadding(new Insets(6, 0, 0, 0));
        installBox.setVisible(false);
        installBox.setManaged(false);
        Label heading = new Label("Machines");
        heading.setStyle("-fx-font-weight: bold;");
        VBox pane = new VBox(4, heading, machines, installBox);
        pane.setPadding(new Insets(8, 8, 8, 10));
        pane.setMinWidth(220);
        return pane;
    }

    private Region machinePane() {
        machineHeading.setStyle("-fx-font-weight: bold; -fx-font-size: 14px;");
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
        Label heading = new Label("Kouriers");
        heading.setStyle("-fx-font-weight: bold;");
        VBox pane = new VBox(6, machineHeading, machineDetails, heading, kouriers);
        pane.setPadding(new Insets(8, 10, 8, 8));
        return pane;
    }

    private static TableColumn<KourierRow, String> text(String title, double width,
                                                        java.util.function.Function<KourierRow, String> value) {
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
        Label heading = new Label("Chain of the chosen kourier");
        heading.setStyle("-fx-font-weight: bold;");
        VBox pane = new VBox(4, heading, chain);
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

    private void act(NodeAction action) {
        Machine machine = machines.getSelectionModel().getSelectedItem();
        if (machine == null || !model.allowed(machine, action)) {
            return;
        }
        NodeState state = model.reading(machine).state();
        if (action.confirmedIn(state) && !confirmation.confirmed(question(action, machine),
                consequence(action, machine), action.label(state))) {
            return;
        }
        model.perform(machine, action);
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

    /** Shows the model as it is now. Call it on the JavaFX thread. */
    void update() {
        updating = true;
        try {
            machines.refresh();
            Machine machine = machines.getSelectionModel().getSelectedItem();
            NodeState state = machine == null ? NodeState.CHECKING : model.reading(machine).state();
            for (Map.Entry<NodeAction, Button> button : buttons.entrySet()) {
                button.getValue().setText(button.getKey().label(state));
                button.getValue().setDisable(machine == null || !model.allowed(machine, button.getKey()));
            }
            testAgents.setDisable(machine == null || !model.allowed(machine, NodeAction.LAUNCH_APPROVAL));
            showMachine(machine);
            showKouriers();
            showChain();
            showInstall(machine);
            answer.setText(machine == null ? "" : model.lastAnswer(machine));
            answer.setVisible(!answer.getText().isEmpty());
            answer.setManaged(!answer.getText().isEmpty());
            failure.setText(machine == null ? "" : model.failure(machine));
        } finally {
            updating = false;
        }
    }

    private void showMachine(Machine machine) {
        if (machine == null) {
            machineHeading.setText("No machine chosen");
            machineDetails.setText("");
            return;
        }
        MachineReading reading = model.reading(machine);
        machineHeading.setText(machine.shownName() + ": " + stateWords(machine, reading));
        NodeStatus status = reading.status();
        if (status == null) {
            machineDetails.setText(switch (reading.state()) {
                case CHECKING -> "Reading the machine.";
                case UNREACHABLE -> "The machine does not answer. It is tried again every "
                        + FleetModel.UNREACHABLE_RETRY.toSeconds() + " seconds, or when you choose Refresh.";
                case NOT_INSTALLED -> "No node is installed on this machine. Install builds one from the source"
                        + " on that machine.";
                case FAILED -> "The node is installed and its state could not be read.";
                case NOT_INITIALISED, STOPPED, RUNNING -> "";
            });
            return;
        }
        List<String> lines = new ArrayList<>();
        lines.add(MachineWords.counts(status) + (MachineWords.version(status).isEmpty() ? ""
                : "; " + MachineWords.version(status)));
        lines.addAll(KourierDashboardCommand.details(status, zone));
        machineDetails.setText(String.join("\n", lines));
    }

    private String stateWords(Machine machine, MachineReading reading) {
        String words = MachineWords.state(reading, zone);
        return model.underWay(machine).map(action -> words + " (" + action.underWay() + "…)").orElse(words);
    }

    private void showKouriers() {
        List<KourierRow> rows = model.kouriers();
        String chosen = model.chosenKourier().orElse(null);
        if (!rows.equals(List.copyOf(kourierRows))) {
            kourierRows.setAll(rows);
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
        boolean installing = machine != null && model.underWay(machine).filter(NodeAction.INSTALL::equals).isPresent();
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

    /** One machine's row: its name, the state of its node in words, its counts and its version. */
    private final class MachineCell extends ListCell<Machine> {

        private final Label name = new Label();
        private final Label state = new Label();
        private final Label counts = new Label();
        private final Label version = new Label();
        private final VBox box = new VBox(1, name, state, counts, version);

        private MachineCell() {
            name.setStyle("-fx-font-weight: bold;");
            counts.setWrapText(true);
            version.setStyle("-fx-opacity: 0.7;");
            box.setPadding(new Insets(3, 0, 3, 0));
            setPrefWidth(0);
        }

        @Override
        protected void updateItem(Machine machine, boolean empty) {
            super.updateItem(machine, empty);
            if (empty || machine == null) {
                setGraphic(null);
                return;
            }
            MachineReading reading = model.reading(machine);
            name.setText(machine.shownName());
            state.setText(stateWords(machine, reading));
            NodeStatus status = reading.status();
            show(counts, status == null ? "" : MachineWords.counts(status));
            show(version, status == null ? "" : MachineWords.version(status));
            setGraphic(box);
        }

        private static void show(Label label, String text) {
            label.setText(text);
            label.setVisible(!text.isEmpty());
            label.setManaged(!text.isEmpty());
        }
    }
}
