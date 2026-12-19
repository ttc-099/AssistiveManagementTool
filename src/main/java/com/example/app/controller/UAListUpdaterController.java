package com.example.app.controller;

import com.example.app.service.addTools.UALists.UAListUpdaterService;
import com.example.app.service.addTools.UALists.UAListUpdaterService.UAUpdateResult;
import com.example.app.util.Ui;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** UA List Updater tool. Builds the UA list for one intake from the main database and an existing UA list. */
public class UAListUpdaterController {

    private static final Logger logger = LoggerFactory.getLogger(UAListUpdaterController.class);
    private static final String CUSTOM = "Custom";
    private static final List<String> DISPLAY_HEADERS = List.of(
            "No", "Student ID", "Surname", "Given Name",
            "NRIC / Passport No", "Nationality", "Country", "Intake", "Decision");

    @FXML private VBox root;
    @FXML private Label statusLabel;
    @FXML private Button loadMainDbBtn;
    @FXML private Button loadUaListBtn;
    @FXML private Button generateBtn;
    @FXML private Button exportBtn;
    @FXML private Label mainDbLabel;
    @FXML private Label uaListLabel;
    @FXML private TableView<Map<String, String>> previewTable;
    @FXML private ComboBox<String> intakeSelector;
    @FXML private TextField customIntakeField;
    @FXML private ListView<String> newAdditionsList;
    @FXML private Label totalNewLabel;
    @FXML private Label totalExistingLabel;
    @FXML private Label totalOverallLabel;

    private final UAListUpdaterService service = new UAListUpdaterService();
    private final BooleanProperty busy = new SimpleBooleanProperty(false);
    private final BooleanProperty hasFiles = new SimpleBooleanProperty(false);
    private final BooleanProperty hasResult = new SimpleBooleanProperty(false);
    /** Set when the intake changes after a result, so a stale list cannot be exported. */
    private final BooleanProperty stale = new SimpleBooleanProperty(false);
    private File mainDatabaseFile;
    private File existingUAListFile;
    private UAUpdateResult updateResult;

    private record UAListSheet(List<String> headers, List<Map<String, String>> rows) {
    }

    @FXML
    public void initialize() {
        intakeSelector.getItems().setAll(presetIntakes());
        intakeSelector.getItems().add(CUSTOM);
        intakeSelector.getSelectionModel().selectFirst();

        customIntakeField.setPromptText("Type an intake, for example July " + (LocalDate.now().getYear() + 1));
        customIntakeField.visibleProperty().bind(Bindings.createBooleanBinding(
                () -> CUSTOM.equals(intakeSelector.getValue()), intakeSelector.valueProperty()));
        customIntakeField.managedProperty().bind(customIntakeField.visibleProperty());

        // The list is built only by the Generate button. Changing the intake marks the old result stale.
        intakeSelector.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (hasResult.get()) markStale();
        });
        customIntakeField.textProperty().addListener((obs, oldVal, newVal) -> {
            if (hasResult.get()) markStale();
        });

        loadMainDbBtn.disableProperty().bind(busy);
        loadUaListBtn.disableProperty().bind(busy);
        intakeSelector.disableProperty().bind(busy);
        customIntakeField.disableProperty().bind(busy);
        generateBtn.disableProperty().bind(Bindings.or(busy,
                Bindings.or(hasFiles.not(), Bindings.createBooleanBinding(
                        () -> getSelectedIntake().isEmpty(), intakeSelector.valueProperty(),
                        customIntakeField.textProperty()))));
        exportBtn.disableProperty().bind(Bindings.or(busy, Bindings.or(hasResult.not(), stale)));

        previewTable.setPlaceholder(new Label("Load the main database and the existing UA list to begin."));
        newAdditionsList.setPlaceholder(new Label("No new additions for this intake."));
        clearTotals();

        setStatus("Load the main database and the existing UA list, then choose the intake.", "status");
    }

    /** April, July and September intakes of next year, the usual admissions cycle. */
    private static List<String> presetIntakes() {
        int year = LocalDate.now().getYear() + 1;
        return List.of("April " + year, "July " + year, "September " + year);
    }

    private Window owner() {
        return Ui.ownerOf(root);
    }

    private void setStatus(String text, String styleClass) {
        statusLabel.setText(text);
        statusLabel.getStyleClass().setAll("status", styleClass);
    }

    private String getSelectedIntake() {
        if (CUSTOM.equals(intakeSelector.getValue())) {
            return customIntakeField.getText() == null ? "" : customIntakeField.getText().trim();
        }
        return intakeSelector.getValue() == null ? "" : intakeSelector.getValue();
    }

    private void markStale() {
        stale.set(true);
        setStatus("The intake changed. Click Generate UA List to rebuild it.", "status-warn");
    }

    private void clearTotals() {
        totalNewLabel.setText("New 0");
        totalExistingLabel.setText("Existing 0");
        totalOverallLabel.setText("Total 0");
    }

    // ===== FILE LOADING =====

    @FXML
    private void handleLoadMainDb() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Select Main Database");
        fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel Files", "*.xlsx", "*.xls"));
        File file = fileChooser.showOpenDialog(owner());
        if (file == null) return;

        mainDatabaseFile = file;
        mainDbLabel.setText(file.getName());
        mainDbLabel.setTooltip(new Tooltip(file.getAbsolutePath()));
        mainDbLabel.getStyleClass().setAll("status", "status-ok");
        filesChanged();
    }

    @FXML
    private void handleLoadUAList() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Select Existing UA List");
        fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel Files", "*.xlsx", "*.xls"));
        File file = fileChooser.showOpenDialog(owner());
        if (file == null) return;

        existingUAListFile = file;
        uaListLabel.setText(file.getName());
        uaListLabel.setTooltip(new Tooltip(file.getAbsolutePath()));
        uaListLabel.getStyleClass().setAll("status", "status-ok");

        busy.set(true);
        setStatus("Reading " + file.getName() + ".", "status-info");
        Task<UAListSheet> task = new Task<>() {
            @Override
            protected UAListSheet call() throws Exception {
                return new UAListSheet(service.getHeaders(file), service.loadExcelFile(file));
            }
        };
        task.setOnSucceeded(e -> {
            busy.set(false);
            showTable(task.getValue().rows(), task.getValue().headers(), "No rows in the UA list.");
            filesChanged();
        });
        task.setOnFailed(e -> {
            busy.set(false);
            logger.error("Could not read the UA list {}", file.getName(), task.getException());
            setStatus("The UA list could not be read. " + message(task.getException()), "status-error");
        });
        Thread thread = new Thread(task, "ua-list-read");
        thread.setDaemon(true);
        thread.start();
    }

    private void filesChanged() {
        boolean both = mainDatabaseFile != null && existingUAListFile != null;
        hasFiles.set(both);
        if (both) {
            setStatus("Choose the intake, then click Generate UA List.", "status-info");
        } else if (mainDatabaseFile != null) {
            setStatus("Main database loaded. Load the existing UA list.", "status-info");
        } else {
            setStatus("UA list loaded. Load the main database.", "status-info");
        }
    }

    // ===== GENERATE =====

    @FXML
    private void handleGenerate() {
        if (mainDatabaseFile == null || existingUAListFile == null || busy.get()) return;
        String intake = getSelectedIntake();
        if (intake.isEmpty()) {
            setStatus("Choose or type an intake first.", "status-error");
            return;
        }

        File main = mainDatabaseFile;
        File existing = existingUAListFile;
        busy.set(true);
        hasResult.set(false);
        stale.set(false);
        setStatus("Building the UA list for " + intake + ".", "status-info");

        Task<UAUpdateResult> task = new Task<>() {
            @Override
            protected UAUpdateResult call() throws Exception {
                return service.processFiles(main, existing, intake);
            }
        };
        task.setOnSucceeded(e -> {
            updateResult = task.getValue();
            showResult(updateResult);
            hasResult.set(true);
            busy.set(false);
            int fresh = updateResult.getTotalNew();
            setStatus(fresh == 0
                    ? "No new students for " + intake + ". The UA list is up to date."
                    : "Found " + fresh + (fresh == 1 ? " new student" : " new students") + " for " + intake
                            + ". Ready to export.", "status-ok");
        });
        task.setOnFailed(e -> {
            busy.set(false);
            logger.error("UA list generation failed", task.getException());
            setStatus("The UA list could not be built. " + message(task.getException()), "status-error");
        });
        Thread thread = new Thread(task, "ua-list-generate");
        thread.setDaemon(true);
        thread.start();
    }

    private void showResult(UAUpdateResult result) {
        List<Map<String, String>> rows = result.getAllUAStudents();
        if (rows == null || rows.isEmpty()) {
            previewTable.getItems().clear();
            previewTable.getColumns().clear();
            previewTable.setPlaceholder(new Label("No UA students found for this intake."));
        } else {
            showTable(rows, result.getHeaders(), null);
        }

        newAdditionsList.getItems().setAll(result.getNewAdditions());
        totalNewLabel.setText("New " + result.getTotalNew());
        totalExistingLabel.setText("Existing " + result.getTotalExisting());
        totalOverallLabel.setText("Total " + rows.size());
    }

    /** Shows the known columns when they exist, otherwise every column the file carries. */
    private void showTable(List<Map<String, String>> rows, List<String> headers, String emptyMessage) {
        previewTable.getItems().clear();
        previewTable.getColumns().clear();
        if (rows == null || rows.isEmpty()) {
            if (emptyMessage != null) {
                previewTable.setPlaceholder(new Label(emptyMessage));
            }
            return;
        }

        Set<String> available = new LinkedHashSet<>(headers == null ? List.of() : headers);
        List<String> shown = new ArrayList<>();
        for (String header : DISPLAY_HEADERS) {
            if (available.remove(header)) {
                shown.add(header);
            }
        }
        shown.addAll(available);

        for (String header : shown) {
            TableColumn<Map<String, String>, String> column = new TableColumn<>(header);
            column.setCellValueFactory(cellData -> new SimpleStringProperty(
                    cellData.getValue().getOrDefault(header, "")));
            column.setPrefWidth(Math.max(100, Math.min(260, header.length() * 8 + 40)));
            previewTable.getColumns().add(column);
        }
        previewTable.setPlaceholder(new Label("No rows to show."));
        previewTable.setItems(FXCollections.observableArrayList(rows));
    }

    // ===== EXPORT =====

    @FXML
    private void handleExport() {
        UAUpdateResult result = updateResult;
        if (result == null || busy.get() || stale.get()) return;

        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Export UA List");
        fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel Files", "*.xlsx"));
        fileChooser.setInitialFileName("UA_List_" + windowsSafe(result.getIntake()) + ".xlsx");
        File file = fileChooser.showSaveDialog(owner());
        if (file == null) return;

        busy.set(true);
        setStatus("Exporting " + file.getName() + ".", "status-info");
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                service.exportUAList(result, file);
                return null;
            }
        };
        task.setOnSucceeded(e -> {
            busy.set(false);
            setStatus("Exported " + file.getName() + ".", "status-ok");
        });
        task.setOnFailed(e -> {
            busy.set(false);
            logger.error("UA list export failed", task.getException());
            setStatus("The file could not be written. " + message(task.getException()), "status-error");
        });
        Thread thread = new Thread(task, "ua-list-export");
        thread.setDaemon(true);
        thread.start();
    }

    /** Windows rejects these characters in file names. */
    private static String windowsSafe(String text) {
        return (text == null ? "intake" : text).trim().replaceAll("[\\\\/:*?\"<>|]", "-");
    }

    @FXML
    private void handleClose() {
        if (root.getScene() != null && root.getScene().getWindow() instanceof Stage stage) {
            stage.close();
        }
    }

    private static String message(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() != null ? root.getMessage() : root.toString();
    }
}
