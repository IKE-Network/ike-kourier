package network.ike.kourier.dashboard;

import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.geometry.Insets;
import javafx.scene.Parent;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.StringConverter;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The contents of the "Add a station" dialog: a choice of machine, a field for the name and a box to
 * tick for each role, over an {@link AddStationForm} that decides whether the station can be added. The
 * dialog's OK button is disabled while {@link #invalidProperty()} holds, and the reason is shown.
 */
public final class AddStationPane {

    private final AddStationForm form;
    private final ReadOnlyBooleanWrapper invalid = new ReadOnlyBooleanWrapper(true);
    private final VBox root = new VBox(10);

    final ComboBox<Machine> machine = new ComboBox<>();
    final TextField name = new TextField();
    final Map<ServiceKind, CheckBox> roles = new EnumMap<>(ServiceKind.class);
    final Label problem = new Label();

    /**
     * Builds the contents over a form. Call it on the JavaFX thread.
     *
     * @param form what is filled in
     */
    public AddStationPane(AddStationForm form) {
        this.form = Objects.requireNonNull(form, "form");
        machine.getItems().setAll(form.machines());
        machine.setConverter(new StringConverter<>() {
            @Override
            public String toString(Machine shown) {
                return shown == null ? "" : shown.shownName();
            }

            @Override
            public Machine fromString(String text) {
                return form.machines().stream().filter(one -> one.shownName().equals(text)).findFirst().orElse(null);
            }
        });
        machine.getSelectionModel().select(form.machine());
        machine.getSelectionModel().selectedItemProperty().addListener((observable, was, now) -> {
            form.machine(now);
            check();
        });
        name.setPromptText("such as mail-1");
        name.setText(form.name());
        name.textProperty().addListener((observable, was, now) -> {
            form.name(now);
            check();
        });
        VBox ticks = new VBox(4);
        for (ServiceKind role : ServiceKind.values()) {
            CheckBox box = new CheckBox(role.label());
            box.setSelected(form.roles().contains(role));
            box.selectedProperty().addListener((observable, was, now) -> {
                form.role(role, now);
                check();
            });
            roles.put(role, box);
            ticks.getChildren().add(box);
        }
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        grid.addRow(0, new Label("Machine"), machine);
        grid.addRow(1, new Label("Name"), name);
        grid.addRow(2, new Label("Services"), ticks);
        problem.setWrapText(true);
        problem.setStyle("-fx-opacity: 0.75;");
        root.getChildren().addAll(grid, problem);
        root.setPadding(new Insets(12));
        root.setPrefWidth(420);
        check();
    }

    private void check() {
        Optional<String> why = form.problem();
        invalid.set(why.isPresent());
        problem.setText(why.orElse("The station is created, added to the fleet and started."));
    }

    /**
     * The contents, to put in a dialog.
     *
     * @return the root
     */
    public Parent root() {
        return root;
    }

    /**
     * Whether the station cannot be added as the form stands; the OK button is disabled while it holds.
     *
     * @return the property
     */
    public ReadOnlyBooleanProperty invalidProperty() {
        return invalid.getReadOnlyProperty();
    }

    /**
     * The form this pane fills in.
     *
     * @return the form
     */
    public AddStationForm form() {
        return form;
    }

    /**
     * Asks for a station to add in a dialog over a window. Its OK button is disabled until the name is
     * one a station may have, the machine has no station of that name, and a role is ticked.
     *
     * @param owner answers the window the dialog belongs to
     * @return the asker
     */
    public static KourierDashboardView.StationAsker inDialog(Supplier<Window> owner) {
        return form -> {
            AddStationPane pane = new AddStationPane(form);
            Dialog<ButtonType> dialog = new Dialog<>();
            dialog.setTitle("Kourier Dashboard");
            dialog.setHeaderText("Add a station");
            ButtonType add = new ButtonType("Add the station", ButtonBar.ButtonData.OK_DONE);
            dialog.getDialogPane().getButtonTypes().setAll(ButtonType.CANCEL, add);
            dialog.getDialogPane().setContent(pane.root());
            dialog.getDialogPane().lookupButton(add).disableProperty().bind(pane.invalidProperty());
            Window window = owner.get();
            if (window != null) {
                dialog.initOwner(window);
            }
            Optional<ButtonType> chosen = dialog.showAndWait();
            return chosen.isPresent() && chosen.get() == add && form.valid()
                    ? Optional.of(form.request()) : Optional.empty();
        };
    }
}
