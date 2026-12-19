package com.example.app.controller;

import com.example.app.service.addTools.regions.RegionMassAdderService;
import com.example.app.service.addTools.regions.RegionMassAdderService.FileProcessResult;
import com.example.app.util.Ui;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Region Mass Adder tool. Adds a Region column to workbooks from a country to region mapping. */
public class RegionMassAdderController {

    private static final Logger logger = LoggerFactory.getLogger(RegionMassAdderController.class);

    @FXML private VBox root;
    @FXML private ListView<File> fileListView;
    @FXML private TableView<Map<String, String>> previewTable;
    @FXML private Label statusLabel;
    @FXML private Label fileCountLabel;
    @FXML private Label processedCountLabel;
    @FXML private Label validationLabel;
    @FXML private Label previewInfoLabel;
    @FXML private Label rowCountLabel;
    @FXML private Button addFilesBtn;
    @FXML private Button removeFileBtn;
    @FXML private Button clearFilesBtn;
    @FXML private Button processFilesBtn;
    @FXML private Button exportFilesBtn;
    @FXML private ComboBox<String> countryColumnSelector;
    @FXML private ComboBox<String> sheetSelector;

    private final RegionMassAdderService regionService = new RegionMassAdderService();
    private final ObservableList<File> selectedFiles = FXCollections.observableArrayList();
    /** Results by file path, so removing a file also drops its result. */
    private final Map<String, FileProcessResult> processedResults = new LinkedHashMap<>();
    private final BooleanProperty busy = new SimpleBooleanProperty(false);
    private final BooleanProperty fileSelected = new SimpleBooleanProperty(false);
    private final BooleanProperty columnSelected = new SimpleBooleanProperty(false);
    private final BooleanProperty hasResults = new SimpleBooleanProperty(false);
    private FileProcessResult currentResult;

    @FXML
    public void initialize() {
        fileListView.setItems(selectedFiles);
        fileListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(File file, boolean empty) {
                super.updateItem(file, empty);
                if (empty || file == null) {
                    setText(null);
                    setTooltip(null);
                } else {
                    setText(file.getName());
                    setTooltip(new Tooltip(file.getAbsolutePath()));
                }
            }
        });

        // Selecting another file refreshes the column list for that file
        fileListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            fileSelected.set(newVal != null);
            columnSelected.set(false);
            countryColumnSelector.getItems().clear();
            sheetSelector.getItems().clear();
            if (newVal != null) {
                refreshColumns(newVal);
            } else {
                validationLabel.setText("No file selected");
                validationLabel.getStyleClass().setAll("status-small");
            }
        });
        countryColumnSelector.valueProperty().addListener((obs, oldVal, newVal) -> columnSelected.set(newVal != null));
        sheetSelector.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (newVal != null && currentResult != null) {
                displaySheetPreview(currentResult, newVal);
            }
        });

        addFilesBtn.disableProperty().bind(busy);
        removeFileBtn.disableProperty().bind(busy);
        clearFilesBtn.disableProperty().bind(busy);
        fileListView.disableProperty().bind(busy);
        countryColumnSelector.disableProperty().bind(busy);
        sheetSelector.disableProperty().bind(busy);
        processFilesBtn.disableProperty().bind(Bindings.or(busy,
                Bindings.or(fileSelected.not(), columnSelected.not())));
        exportFilesBtn.disableProperty().bind(Bindings.or(busy, hasResults.not()));

        previewTable.setColumnResizePolicy(TableView.UNCONSTRAINED_RESIZE_POLICY);
        previewTable.setPlaceholder(new Label("Process a file to preview its rows."));

        validationLabel.setText("No file selected");
        validationLabel.getStyleClass().setAll("status-small");
        setStatus("Add Excel files to begin.", "status");
        updateCountLabels();
    }

    private Window owner() {
        return Ui.ownerOf(root);
    }

    private void setStatus(String text, String styleClass) {
        statusLabel.setText(text);
        statusLabel.getStyleClass().setAll("status", styleClass);
    }

    private void setValidation(String text, String styleClass) {
        validationLabel.setText(text);
        validationLabel.getStyleClass().setAll("status-small", styleClass);
    }

    // ===== FILE LIST =====

    @FXML
    private void handleAddFiles() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Select Excel Files");
        fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel Files", "*.xlsx", "*.xls"));
        List<File> files = fileChooser.showOpenMultipleDialog(owner());
        if (files == null || files.isEmpty()) return;

        selectedFiles.addAll(files);
        updateCountLabels();
        if (fileListView.getSelectionModel().getSelectedItem() == null) {
            fileListView.getSelectionModel().select(files.get(0));
        }
        setStatus("Added " + files.size() + (files.size() == 1 ? " file" : " files")
                + ". Choose the Country column, then click Process File.", "status-info");
    }

    @FXML
    private void handleRemoveFile() {
        File selected = fileListView.getSelectionModel().getSelectedItem();
        if (selected == null) return;
        selectedFiles.remove(selected);
        processedResults.remove(selected.getAbsolutePath());
        hasResults.set(!processedResults.isEmpty());
        updateCountLabels();
        if (selectedFiles.isEmpty()) {
            clearPreview();
            currentResult = null;
            sheetSelector.getItems().clear();
            setStatus("Removed " + selected.getName() + ". Add files to begin.", "status");
        } else {
            setStatus("Removed " + selected.getName() + ".", "status");
        }
    }

    @FXML
    private void handleClearFiles() {
        selectedFiles.clear();
        processedResults.clear();
        hasResults.set(false);
        currentResult = null;
        sheetSelector.getItems().clear();
        clearPreview();
        updateCountLabels();
        setStatus("Cleared all files.", "status");
    }

    private void clearPreview() {
        previewTable.getItems().clear();
        previewTable.getColumns().clear();
        rowCountLabel.setText("");
        previewInfoLabel.setText("Process a file to preview its rows");
    }

    /** Column headers are read off the FX thread because opening a workbook is slow. */
    private void refreshColumns(File file) {
        setValidation("Reading " + file.getName(), "status-info");
        Task<List<String>> task = new Task<>() {
            @Override
            protected List<String> call() throws Exception {
                return regionService.getColumnHeaders(file);
            }
        };
        task.setOnSucceeded(e -> {
            if (!file.equals(fileListView.getSelectionModel().getSelectedItem())) return;
            List<String> columns = task.getValue();
            countryColumnSelector.getItems().setAll(columns);
            String pick = columns.stream()
                    .filter(c -> "country".equalsIgnoreCase(c.trim()))
                    .findFirst()
                    .orElse(columns.isEmpty() ? null : columns.get(0));
            countryColumnSelector.getSelectionModel().select(pick);
            setValidation(file.getName() + " has " + columns.size() + " columns.", "status-ok");
        });
        task.setOnFailed(e -> {
            logger.error("Could not read columns from {}", file.getName(), task.getException());
            if (file.equals(fileListView.getSelectionModel().getSelectedItem())) {
                setValidation(file.getName() + " could not be read. " + message(task.getException()), "status-error");
            }
        });
        Thread thread = new Thread(task, "region-adder-columns");
        thread.setDaemon(true);
        thread.start();
    }

    // ===== PROCESS =====

    @FXML
    private void handleProcessFiles() {
        File selectedFile = fileListView.getSelectionModel().getSelectedItem();
        String countryColumn = countryColumnSelector.getValue();
        if (selectedFile == null || countryColumn == null || busy.get()) return;

        busy.set(true);
        setStatus("Processing " + selectedFile.getName() + ". Regions are added from the country mapping.",
                "status-info");

        Task<FileProcessResult> task = new Task<>() {
            @Override
            protected FileProcessResult call() throws Exception {
                FileProcessResult result = regionService.processSingleFile(selectedFile, countryColumn);
                if (!result.isSuccess()) {
                    throw new IllegalStateException(result.getErrorMessage() == null
                            ? "The file could not be processed." : result.getErrorMessage());
                }
                return result;
            }
        };
        task.setOnSucceeded(e -> {
            FileProcessResult result = task.getValue();
            processedResults.put(selectedFile.getAbsolutePath(), result);
            hasResults.set(true);
            currentResult = result;

            sheetSelector.getItems().setAll(result.getSheetsData().keySet());
            if (!sheetSelector.getItems().isEmpty()) {
                sheetSelector.getSelectionModel().select(0);
            }
            previewInfoLabel.setText("Up to 100 rows per sheet are shown, with the Region column filled in.");
            busy.set(false);
            setStatus(selectedFile.getName() + " processed with " + result.getRowCount() + " rows across "
                    + result.getSheetsData().size() + (result.getSheetsData().size() == 1 ? " sheet." : " sheets."),
                    "status-ok");
        });
        task.setOnFailed(e -> {
            busy.set(false);
            logger.error("Region Mass Adder failed for {}", selectedFile.getName(), task.getException());
            setStatus(selectedFile.getName() + " failed. " + message(task.getException()), "status-error");
        });
        Thread thread = new Thread(task, "region-adder-process");
        thread.setDaemon(true);
        thread.start();
    }

    private void displaySheetPreview(FileProcessResult result, String sheetName) {
        RegionMassAdderService.SheetData sheetData = result.getSheetsData().get(sheetName);
        List<Map<String, String>> data = sheetData == null ? null : sheetData.getPreviewData();
        previewTable.getItems().clear();
        previewTable.getColumns().clear();
        if (sheetData == null || data == null || data.isEmpty()) {
            rowCountLabel.setText("0 rows");
            return;
        }

        for (String header : sheetData.getHeaders()) {
            TableColumn<Map<String, String>, String> column = new TableColumn<>(header);
            column.setCellValueFactory(cellData -> new SimpleStringProperty(
                    cellData.getValue().getOrDefault(header, "")));
            column.setPrefWidth(Math.min(Math.max(120, header.length() * 8 + 40), 350));
            column.setMinWidth(80);
            previewTable.getColumns().add(column);
        }
        previewTable.setItems(FXCollections.observableArrayList(data));
        rowCountLabel.setText(sheetData.getFullData().size() + " rows, " + data.size() + " shown");
    }

    // ===== EXPORT =====

    @FXML
    private void handleExportFiles() {
        if (processedResults.isEmpty() || busy.get()) return;

        DirectoryChooser directoryChooser = new DirectoryChooser();
        directoryChooser.setTitle("Select Export Directory");
        directoryChooser.setInitialDirectory(new File(System.getProperty("user.home")));
        File exportDir = directoryChooser.showDialog(owner());
        if (exportDir == null) return;

        List<FileProcessResult> results = new ArrayList<>(processedResults.values());
        busy.set(true);
        setStatus("Exporting " + results.size() + (results.size() == 1 ? " file" : " files") + " to "
                + exportDir.getName() + ".", "status-info");
        Task<Integer> task = new Task<>() {
            @Override
            protected Integer call() throws Exception {
                return regionService.exportFiles(results, exportDir);
            }
        };
        task.setOnSucceeded(e -> {
            int exported = task.getValue();
            busy.set(false);
            if (exported > 0) {
                setStatus("Exported " + exported + " files to " + exportDir.getAbsolutePath() + ".", "status-ok");
            } else {
                setStatus("No files were exported. Check that every file processed without errors.", "status-warn");
            }
        });
        task.setOnFailed(e -> {
            busy.set(false);
            logger.error("Region Mass Adder export failed", task.getException());
            setStatus("Export failed. " + message(task.getException()), "status-error");
        });
        Thread thread = new Thread(task, "region-adder-export");
        thread.setDaemon(true);
        thread.start();
    }

    private void updateCountLabels() {
        fileCountLabel.setText(selectedFiles.size() + (selectedFiles.size() == 1 ? " file" : " files"));
        processedCountLabel.setText(processedResults.size() + " processed");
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
