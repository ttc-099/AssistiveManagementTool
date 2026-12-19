package com.example.app.controller;

import com.example.app.service.addTools.regions.RegionAnalyserService;
import com.example.app.service.addTools.regions.RegionAnalyserService.AnalysisResult;
import com.example.app.service.addTools.regions.RegionAnalyserService.RegionData;
import com.example.app.util.Ui;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.SortedList;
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
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Region Analyser tool. Compares two application years by region across the loaded workbooks. */
public class RegionAnalyserController {

    private static final Logger logger = LoggerFactory.getLogger(RegionAnalyserController.class);
    private static final String TOTAL = "Total";

    @FXML private VBox root;
    @FXML private Label statusLabel;
    @FXML private Label fileCountLabel;
    @FXML private Label selectedFileLabel;
    @FXML private Label sheetsFoundLabel;
    @FXML private Label rowCountLabel;
    @FXML private Label progressLabel;
    @FXML private ProgressBar progressBar;
    @FXML private TextField year1Field;
    @FXML private TextField year2Field;
    @FXML private Button addFilesBtn;
    @FXML private Button removeFileBtn;
    @FXML private Button clearFilesBtn;
    @FXML private Button generateBtn;
    @FXML private Button exportBtn;
    @FXML private ListView<File> fileListView;
    @FXML private TableView<Map<String, String>> previewTable;

    private final RegionAnalyserService analyserService = new RegionAnalyserService();
    private final ObservableList<File> loadedFiles = FXCollections.observableArrayList();
    private final Set<String> loadedPaths = new LinkedHashSet<>();
    private final BooleanProperty busy = new SimpleBooleanProperty(false);
    private final BooleanProperty hasResult = new SimpleBooleanProperty(false);
    /** Files are loaded and both years are valid. */
    private final BooleanProperty ready = new SimpleBooleanProperty(false);
    private AnalysisResult analysisResult;
    /** The years the last analysis used. Export reads them, not the text fields. */
    private String analysedYear1 = "";
    private String analysedYear2 = "";

    @FXML
    public void initialize() {
        fileListView.setItems(loadedFiles);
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
        fileListView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            if (newVal != null) {
                selectedFileLabel.setText(newVal.getName());
                selectedFileLabel.setTooltip(new Tooltip(newVal.getAbsolutePath()));
                showSheetNames(newVal);
            }
        });

        loadedFiles.addListener((javafx.collections.ListChangeListener<File>) c -> {
            fileCountLabel.setText(loadedFiles.size() + (loadedFiles.size() == 1 ? " file loaded" : " files loaded"));
            checkGenerateReady();
        });
        year1Field.textProperty().addListener((obs, oldVal, newVal) -> checkGenerateReady());
        year2Field.textProperty().addListener((obs, oldVal, newVal) -> checkGenerateReady());

        addFilesBtn.disableProperty().bind(busy);
        removeFileBtn.disableProperty().bind(busy);
        clearFilesBtn.disableProperty().bind(busy);
        fileListView.disableProperty().bind(busy);
        year1Field.disableProperty().bind(busy);
        year2Field.disableProperty().bind(busy);
        generateBtn.disableProperty().bind(Bindings.or(busy, ready.not()));
        exportBtn.disableProperty().bind(Bindings.or(busy, hasResult.not()));

        progressBar.setProgress(0);
        progressBar.visibleProperty().bind(busy);
        progressBar.managedProperty().bind(busy);

        previewTable.setPlaceholder(new Label("Load files, enter two years and click Generate Report."));
        setStatus("Load files and enter two application years.", "status");
    }

    private Window owner() {
        return Ui.ownerOf(root);
    }

    private void setStatus(String text, String styleClass) {
        statusLabel.setText(text);
        statusLabel.getStyleClass().setAll("status", styleClass);
    }

    // ===== YEARS =====

    private static boolean isYear(String text) {
        return text != null && text.matches("\\d{4}");
    }

    private String yearProblem() {
        String year1 = year1Field.getText() == null ? "" : year1Field.getText().trim();
        String year2 = year2Field.getText() == null ? "" : year2Field.getText().trim();
        if (year1.isEmpty() || year2.isEmpty()) return null;
        if (!isYear(year1) || !isYear(year2)) return "Enter each year as four digits, for example 2025.";
        if (year1.equals(year2)) return "Enter two different years.";
        return null;
    }

    private void checkGenerateReady() {
        String year1 = year1Field.getText() == null ? "" : year1Field.getText().trim();
        String year2 = year2Field.getText() == null ? "" : year2Field.getText().trim();
        String problem = yearProblem();
        ready.set(!loadedFiles.isEmpty() && !year1.isEmpty() && !year2.isEmpty() && problem == null);
        if (problem != null) {
            setStatus(problem, "status-warn");
        }
    }

    // ===== FILE LIST =====

    @FXML
    private void handleAddFiles() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Select Excel Files");
        fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel Files", "*.xlsx", "*.xls"));
        List<File> files = fileChooser.showOpenMultipleDialog(owner());
        if (files == null || files.isEmpty()) return;

        int added = 0;
        int duplicates = 0;
        List<File> fresh = new ArrayList<>();
        for (File file : files) {
            String path = canonicalPath(file);
            if (path != null && !loadedPaths.add(path)) {
                duplicates++;
                continue;
            }
            loadedFiles.add(file);
            fresh.add(file);
            added++;
        }

        if (fileListView.getSelectionModel().getSelectedItem() == null && !fresh.isEmpty()) {
            fileListView.getSelectionModel().select(fresh.get(0));
        }

        String message = "Added " + added + (added == 1 ? " file" : " files") + ".";
        if (duplicates > 0) {
            message += " " + duplicates + (duplicates == 1 ? " file was" : " files were") + " already in the list.";
        }
        setStatus(message + " Enter two years and click Generate Report.", "status-info");
    }

    private static String canonicalPath(File file) {
        try {
            return file.getCanonicalFile().getPath();
        } catch (IOException e) {
            return file.getAbsolutePath();
        }
    }

    @FXML
    private void handleRemoveFile() {
        File selected = fileListView.getSelectionModel().getSelectedItem();
        if (selected == null) return;
        loadedPaths.remove(canonicalPath(selected));
        loadedFiles.remove(selected);
        if (loadedFiles.isEmpty()) {
            selectedFileLabel.setText("None");
            selectedFileLabel.setTooltip(null);
            sheetsFoundLabel.setText("-");
        }
        setStatus("Removed " + selected.getName() + ".", "status");
    }

    @FXML
    private void handleClearFiles() {
        loadedFiles.clear();
        loadedPaths.clear();
        selectedFileLabel.setText("None");
        selectedFileLabel.setTooltip(null);
        sheetsFoundLabel.setText("-");
        clearResults();
        setStatus("Cleared all files.", "status");
    }

    private void clearResults() {
        analysisResult = null;
        hasResult.set(false);
        previewTable.getItems().clear();
        previewTable.getColumns().clear();
        previewTable.setPlaceholder(new Label("Load files, enter two years and click Generate Report."));
        rowCountLabel.setText("0 rows");
        progressLabel.setText("");
    }

    /** Sheet names are read off the FX thread because opening a workbook is slow. */
    private void showSheetNames(File file) {
        sheetsFoundLabel.setText("Reading sheets");
        Task<List<String>> task = new Task<>() {
            @Override
            protected List<String> call() throws Exception {
                return analyserService.getSheetNames(file);
            }
        };
        task.setOnSucceeded(e -> {
            if (file.equals(fileListView.getSelectionModel().getSelectedItem())) {
                sheetsFoundLabel.setText(String.join(", ", task.getValue()));
            }
        });
        task.setOnFailed(e -> {
            logger.error("Could not read sheet names from {}", file.getName(), task.getException());
            if (file.equals(fileListView.getSelectionModel().getSelectedItem())) {
                sheetsFoundLabel.setText("The file could not be read");
            }
        });
        Thread thread = new Thread(task, "region-sheet-names");
        thread.setDaemon(true);
        thread.start();
    }

    // ===== ANALYSIS =====

    @FXML
    private void handleGenerate() {
        if (loadedFiles.isEmpty() || busy.get()) return;
        String year1 = year1Field.getText().trim();
        String year2 = year2Field.getText().trim();
        String problem = yearProblem();
        if (problem != null || year1.isEmpty() || year2.isEmpty()) {
            setStatus(problem != null ? problem : "Enter both years.", "status-error");
            return;
        }

        busy.set(true);
        hasResult.set(false);
        setStatus("Analysing " + loadedFiles.size() + (loadedFiles.size() == 1 ? " file" : " files") + ".",
                "status-info");

        List<File> files = new ArrayList<>(loadedFiles);
        Task<AnalysisResult> task = new Task<>() {
            @Override
            protected AnalysisResult call() throws Exception {
                return analyserService.analyseFiles(files, year1, year2, progress -> updateProgress(progress, 1.0));
            }
        };
        progressBar.progressProperty().bind(task.progressProperty());
        progressLabel.textProperty().bind(Bindings.createStringBinding(
                () -> task.getProgress() < 0 ? "" : "Processing " + (int) Math.round(task.getProgress() * 100) + "%",
                task.progressProperty()));
        task.setOnSucceeded(e -> {
            analysisResult = task.getValue();
            analysedYear1 = year1;
            analysedYear2 = year2;
            renderAnalysisTable(analysisResult, year1, year2);
            hasResult.set(true);
            busy.set(false);
            setStatus("Analysis complete with " + analysisResult.getTotalRegions() + " regions.", "status-ok");
        });
        task.setOnFailed(e -> {
            busy.set(false);
            logger.error("Region analysis failed", task.getException());
            Ui.showError(owner(), "Region Analysis",
                    "The files could not be analysed. " + message(task.getException()));
            setStatus("Analysis failed.", "status-error");
        });
        Thread thread = new Thread(task, "region-analysis");
        thread.setDaemon(true);
        thread.start();
    }

    private void renderAnalysisTable(AnalysisResult result, String year1, String year2) {
        previewTable.getColumns().clear();

        TableColumn<Map<String, String>, String> regionCol = column("Region", "Region", false, "col-region");
        regionCol.setSortable(false);
        regionCol.setPrefWidth(160);

        TableColumn<Map<String, String>, Number> foundationApps = metric("Applications", "header-apps");
        foundationApps.getColumns().addAll(numberColumn(year1, "Foundation_Apps_" + year1),
                numberColumn(year2, "Foundation_Apps_" + year2));
        TableColumn<Map<String, String>, Number> foundationOffers = metric("Offers", "header-offers");
        foundationOffers.getColumns().addAll(numberColumn(year1, "Foundation_Offers_" + year1),
                numberColumn(year2, "Foundation_Offers_" + year2));
        TableColumn<Map<String, String>, Number> foundationAccept = metric("Acceptances", "header-accepts");
        foundationAccept.getColumns().addAll(numberColumn(year1, "Foundation_Accept_" + year1),
                numberColumn(year2, "Foundation_Accept_" + year2));
        TableColumn<Map<String, String>, Number> foundationHeader = metric("Foundation Programmes", "header-foundation");
        foundationHeader.getColumns().addAll(foundationApps, foundationOffers, foundationAccept);

        TableColumn<Map<String, String>, Number> ugpgApps = metric("Applications", "header-apps");
        ugpgApps.getColumns().addAll(numberColumn(year1, "UGPG_Apps_" + year1),
                numberColumn(year2, "UGPG_Apps_" + year2));
        TableColumn<Map<String, String>, Number> ugpgOffers = metric("Offers", "header-offers");
        ugpgOffers.getColumns().addAll(numberColumn(year1, "UGPG_Offers_" + year1),
                numberColumn(year2, "UGPG_Offers_" + year2));
        TableColumn<Map<String, String>, Number> ugpgAccept = metric("Acceptances", "header-accepts");
        ugpgAccept.getColumns().addAll(numberColumn(year1, "UGPG_Accept_" + year1),
                numberColumn(year2, "UGPG_Accept_" + year2));
        TableColumn<Map<String, String>, Number> ugpgHeader = metric("UG and PG Programmes", "header-ugpg");
        ugpgHeader.getColumns().addAll(ugpgApps, ugpgOffers, ugpgAccept);

        previewTable.getColumns().addAll(regionCol, foundationHeader, ugpgHeader);

        List<String> regions = new ArrayList<>(result.getRegionData().keySet());
        Collections.sort(regions);
        regions.add(TOTAL);

        ObservableList<Map<String, String>> tableData = FXCollections.observableArrayList();
        for (String region : regions) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("Region", region);
            if (TOTAL.equals(region)) {
                row.put("Foundation_Apps_" + year1, String.valueOf(result.getTotalFoundationApps(year1)));
                row.put("Foundation_Apps_" + year2, String.valueOf(result.getTotalFoundationApps(year2)));
                row.put("Foundation_Offers_" + year1, String.valueOf(result.getTotalFoundationOffers(year1)));
                row.put("Foundation_Offers_" + year2, String.valueOf(result.getTotalFoundationOffers(year2)));
                row.put("Foundation_Accept_" + year1, String.valueOf(result.getTotalFoundationAccept(year1)));
                row.put("Foundation_Accept_" + year2, String.valueOf(result.getTotalFoundationAccept(year2)));
                row.put("UGPG_Apps_" + year1, String.valueOf(result.getTotalUGPGApps(year1)));
                row.put("UGPG_Apps_" + year2, String.valueOf(result.getTotalUGPGApps(year2)));
                row.put("UGPG_Offers_" + year1, String.valueOf(result.getTotalUGPGOffers(year1)));
                row.put("UGPG_Offers_" + year2, String.valueOf(result.getTotalUGPGOffers(year2)));
                row.put("UGPG_Accept_" + year1, String.valueOf(result.getTotalUGPGAccept(year1)));
                row.put("UGPG_Accept_" + year2, String.valueOf(result.getTotalUGPGAccept(year2)));
            } else {
                RegionData regionData = result.getRegionData().get(region);
                if (regionData != null) {
                    row.put("Foundation_Apps_" + year1, String.valueOf(regionData.getFoundationApps(year1)));
                    row.put("Foundation_Apps_" + year2, String.valueOf(regionData.getFoundationApps(year2)));
                    row.put("Foundation_Offers_" + year1, String.valueOf(regionData.getFoundationOffers(year1)));
                    row.put("Foundation_Offers_" + year2, String.valueOf(regionData.getFoundationOffers(year2)));
                    row.put("Foundation_Accept_" + year1, String.valueOf(regionData.getFoundationAccept(year1)));
                    row.put("Foundation_Accept_" + year2, String.valueOf(regionData.getFoundationAccept(year2)));
                    row.put("UGPG_Apps_" + year1, String.valueOf(regionData.getUgpgApps(year1)));
                    row.put("UGPG_Apps_" + year2, String.valueOf(regionData.getUgpgApps(year2)));
                    row.put("UGPG_Offers_" + year1, String.valueOf(regionData.getUgpgOffers(year1)));
                    row.put("UGPG_Offers_" + year2, String.valueOf(regionData.getUgpgOffers(year2)));
                    row.put("UGPG_Accept_" + year1, String.valueOf(regionData.getUgpgAccept(year1)));
                    row.put("UGPG_Accept_" + year2, String.valueOf(regionData.getUgpgAccept(year2)));
                }
            }
            tableData.add(row);
        }

        // Sorting never moves the Total row away from the bottom
        SortedList<Map<String, String>> sorted = new SortedList<>(tableData);
        sorted.comparatorProperty().bind(Bindings.createObjectBinding(
                () -> pinnedBelowTotal(previewTable.getComparator()), previewTable.comparatorProperty()));
        previewTable.setItems(sorted);

        previewTable.setRowFactory(tv -> new TableRow<>() {
            @Override
            protected void updateItem(Map<String, String> item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove("total-row");
                if (item != null && !empty && TOTAL.equals(item.get("Region"))) {
                    getStyleClass().add("total-row");
                }
            }
        });

        rowCountLabel.setText(tableData.size() + (tableData.size() == 1 ? " row" : " rows"));
    }

    private static Comparator<Map<String, String>> pinnedBelowTotal(Comparator<Map<String, String>> base) {
        if (base == null) return null;
        return (a, b) -> {
            boolean aTotal = TOTAL.equals(a.get("Region"));
            boolean bTotal = TOTAL.equals(b.get("Region"));
            if (aTotal == bTotal) return aTotal ? 0 : base.compare(a, b);
            return aTotal ? 1 : -1;
        };
    }

    private static TableColumn<Map<String, String>, Number> metric(String title, String styleClass) {
        TableColumn<Map<String, String>, Number> column = new TableColumn<>(title);
        column.getStyleClass().add(styleClass);
        column.setSortable(false);
        return column;
    }

    private static TableColumn<Map<String, String>, Number> numberColumn(String title, String key) {
        TableColumn<Map<String, String>, Number> column = new TableColumn<>(title);
        column.getStyleClass().add("num");
        column.setCellValueFactory(data -> new SimpleIntegerProperty(parse(data.getValue().get(key))));
        column.setComparator(Comparator.comparingDouble(Number::doubleValue));
        return column;
    }

    private static TableColumn<Map<String, String>, String> column(String title, String key, boolean sortable,
                                                                   String styleClass) {
        TableColumn<Map<String, String>, String> column = new TableColumn<>(title);
        column.getStyleClass().add(styleClass);
        column.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().getOrDefault(key, "")));
        column.setSortable(sortable);
        return column;
    }

    private static int parse(String value) {
        if (value == null || value.isBlank()) return 0;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ===== EXPORT =====

    @FXML
    private void handleExport() {
        AnalysisResult result = analysisResult;
        if (result == null || busy.get()) return;

        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Export to Excel");
        fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel Files", "*.xlsx"));
        fileChooser.setInitialFileName("Region_Analysis_" + analysedYear1 + "_" + analysedYear2 + ".xlsx");
        File file = fileChooser.showSaveDialog(owner());
        if (file == null) return;

        busy.set(true);
        setStatus("Exporting " + file.getName(), "status-info");
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                analyserService.exportReport(result, file, analysedYear1, analysedYear2);
                return null;
            }
        };
        task.setOnSucceeded(e -> {
            busy.set(false);
            setStatus("Exported " + file.getName() + " for " + analysedYear1 + " and " + analysedYear2 + ".",
                    "status-ok");
        });
        task.setOnFailed(e -> {
            busy.set(false);
            logger.error("Region export failed", task.getException());
            Ui.showError(owner(), "Export to Excel",
                    "The report could not be written to " + file.getName() + ". " + message(task.getException()));
            setStatus("Export failed.", "status-error");
        });
        Thread thread = new Thread(task, "region-export");
        thread.setDaemon(true);
        thread.start();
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
