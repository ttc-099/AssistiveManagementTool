package com.example.app.controller;

import com.example.app.service.addTools.countries.CountryAnalyserService;
import com.example.app.service.addTools.countries.CountryAnalyserService.CountryAnalysisResult;
import com.example.app.service.addTools.countries.CountryAnalyserService.CountryCount;
import com.example.app.util.Ui;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.Map;

/** Country Analyser tool. Counts applications by country in the FY data and UGPG data sheets. */
public class CountryAnalyserController {

    private static final Logger logger = LoggerFactory.getLogger(CountryAnalyserController.class);
    private static final String FY_SHEET = "FY data";
    private static final String UGPG_SHEET = "UGPG data";

    @FXML private VBox root;
    @FXML private Label statusLabel;
    @FXML private Label selectedFileLabel;
    @FXML private Button loadBtn;
    @FXML private Button analyseBtn;
    @FXML private Button exportBtn;
    @FXML private Button clearBtn;
    @FXML private ProgressBar progressBar;

    @FXML private TableView<CountryCount> fyTable;
    @FXML private TableColumn<CountryCount, Number> fyRankCol;
    @FXML private TableColumn<CountryCount, String> fyCountryCol;
    @FXML private TableColumn<CountryCount, Number> fyCountCol;
    @FXML private Label fyTotalLabel;
    @FXML private Label fyUniqueLabel;

    @FXML private TableView<CountryCount> ugpgTable;
    @FXML private TableColumn<CountryCount, Number> ugpgRankCol;
    @FXML private TableColumn<CountryCount, String> ugpgCountryCol;
    @FXML private TableColumn<CountryCount, Number> ugpgCountCol;
    @FXML private Label ugpgTotalLabel;
    @FXML private Label ugpgUniqueLabel;

    private final CountryAnalyserService service = new CountryAnalyserService();
    private final BooleanProperty busy = new SimpleBooleanProperty(false);
    private final BooleanProperty hasFile = new SimpleBooleanProperty(false);
    private final BooleanProperty hasResults = new SimpleBooleanProperty(false);
    private File loadedFile;
    private Map<String, CountryAnalysisResult> analysisResults;

    @FXML
    public void initialize() {
        setupTable(fyTable, fyRankCol, fyCountryCol, fyCountCol, FY_SHEET);
        setupTable(ugpgTable, ugpgRankCol, ugpgCountryCol, ugpgCountCol, UGPG_SHEET);

        analyseBtn.disableProperty().bind(Bindings.or(busy, hasFile.not()));
        loadBtn.disableProperty().bind(busy);
        clearBtn.disableProperty().bind(busy);
        exportBtn.disableProperty().bind(Bindings.or(busy, hasResults.not()));

        progressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        progressBar.visibleProperty().bind(busy);
        progressBar.managedProperty().bind(busy);

        fyTotalLabel.setText("");
        fyUniqueLabel.setText("");
        ugpgTotalLabel.setText("");
        ugpgUniqueLabel.setText("");
        setStatus("Load an Excel file to begin.", "status");
    }

    private void setupTable(TableView<CountryCount> table,
                            TableColumn<CountryCount, Number> rankCol,
                            TableColumn<CountryCount, String> countryCol,
                            TableColumn<CountryCount, Number> countCol,
                            String sheetName) {
        rankCol.setCellValueFactory(c -> new SimpleIntegerProperty(0));
        rankCol.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(Number item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || getTableRow() == null || getTableRow().getItem() == null ? null
                        : String.valueOf(getIndex() + 1));
            }
        });
        rankCol.setSortable(false);
        countryCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue() == null ? "" : c.getValue().getCountry()));
        countCol.setCellValueFactory(c -> new SimpleIntegerProperty(
                c.getValue() == null ? 0 : c.getValue().getCount()));
        countCol.setSortType(TableColumn.SortType.DESCENDING);
        table.getSortOrder().add(countCol);

        // Double-click or Enter on a country opens its course breakdown
        table.setRowFactory(tv -> {
            TableRow<CountryCount> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 2 && !row.isEmpty()) {
                    handleCountryDrillDown(row.getItem().getCountry(), sheetName);
                }
            });
            return row;
        });
        table.setOnKeyPressed(event -> {
            if ((event.getCode() == KeyCode.ENTER || event.getCode() == KeyCode.SPACE)
                    && table.getSelectionModel().getSelectedItem() != null) {
                handleCountryDrillDown(table.getSelectionModel().getSelectedItem().getCountry(), sheetName);
                event.consume();
            }
        });
    }

    private void setStatus(String text, String styleClass) {
        statusLabel.setText(text);
        statusLabel.getStyleClass().setAll("status", styleClass);
    }

    private Window owner() {
        return Ui.ownerOf(root);
    }

    // ================================================================

    @FXML
    private void handleLoadFile() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Select Excel File");
        fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel Files", "*.xlsx", "*.xls"));
        File file = fileChooser.showOpenDialog(owner());
        if (file == null) return;

        loadedFile = file;
        hasFile.set(true);
        selectedFileLabel.setText(file.getName());
        selectedFileLabel.setTooltip(new Tooltip(file.getAbsolutePath()));
        setStatus("Click Analyse to count applications by country.", "status-info");
    }

    @FXML
    private void handleAnalyse() {
        File file = loadedFile;
        if (file == null || busy.get()) return;

        busy.set(true);
        hasResults.set(false);
        setStatus("Reading " + file.getName(), "status-info");

        Task<Map<String, CountryAnalysisResult>> task = new Task<>() {
            @Override
            protected Map<String, CountryAnalysisResult> call() throws Exception {
                return service.analyseFile(file);
            }
        };
        task.setOnSucceeded(e -> {
            analysisResults = task.getValue();
            displayResults(analysisResults);
            hasResults.set(analysisResults != null && !analysisResults.isEmpty());
            busy.set(false);
            setStatus("Analysis complete. Double-click a country or press Enter to see its course breakdown.",
                    "status-ok");
        });
        task.setOnFailed(e -> {
            busy.set(false);
            logger.error("Country analysis failed for {}", file.getName(), task.getException());
            Ui.showError(owner(), "Country Analysis",
                    "Could not analyse " + file.getName() + ". " + message(task.getException()));
            setStatus("Analysis failed.", "status-error");
        });
        Thread thread = new Thread(task, "country-analysis");
        thread.setDaemon(true);
        thread.start();
    }

    private void displayResults(Map<String, CountryAnalysisResult> results) {
        showSheetResult(results.get(FY_SHEET), fyTable, fyTotalLabel, fyUniqueLabel, "FY data");
        showSheetResult(results.get(UGPG_SHEET), ugpgTable, ugpgTotalLabel, ugpgUniqueLabel, "UGPG data");
    }

    private void showSheetResult(CountryAnalysisResult result, TableView<CountryCount> table,
                                 Label totalLabel, Label uniqueLabel, String sheetName) {
        table.getItems().clear();
        if (result == null) {
            table.setPlaceholder(new Label("No " + sheetName + " sheet in the workbook"));
            totalLabel.setText("");
            uniqueLabel.setText("");
            return;
        }
        table.setPlaceholder(null);
        table.getItems().setAll(result.getTop10());
        table.sort();
        totalLabel.setText(result.getTotalRows() + (result.getTotalRows() == 1 ? " application" : " applications"));
        uniqueLabel.setText(result.getUniqueCountries() + " countries");
    }

    private void handleCountryDrillDown(String country, String sheetName) {
        if (busy.get() || analysisResults == null) {
            setStatus("Run Analyse before opening a course breakdown.", "status-warn");
            return;
        }
        CountryAnalysisResult result = analysisResults.get(sheetName);
        if (result == null) {
            setStatus("No " + sheetName + " results to break down.", "status-warn");
            return;
        }

        var breakdown = service.getCourseBreakdown(result, country);
        if (breakdown.getTotalStudents() == 0) {
            setStatus("No course data for " + country + " in " + sheetName + ".", "status-warn");
            return;
        }

        try {
            Parent view = Ui.load("/com/example/app/view/CountryDrillDownView.fxml");
            CountryDrillDownController controller = Ui.lastController(view, CountryDrillDownController.class);
            controller.setBreakdown(breakdown);

            Stage stage = new Stage();
            stage.setTitle("Course Breakdown for " + country);
            stage.initOwner(owner());
            stage.initModality(Modality.WINDOW_MODAL);
            stage.setScene(Ui.scene(view, 760, 520));
            stage.showAndWait();
        } catch (Exception e) {
            logger.error("Could not open the course breakdown", e);
            Ui.showError(owner(), "Course Breakdown", "Could not open the breakdown for " + country + ". "
                    + message(e));
        }
    }

    /** Exports every country with its course counts for both sheets. */
    @FXML
    private void handleExport() {
        Map<String, CountryAnalysisResult> results = analysisResults;
        if (results == null || results.isEmpty() || busy.get()) return;

        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Export Full Report");
        fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel Files", "*.xlsx"));
        fileChooser.setInitialFileName("Country_Analysis_Full.xlsx");
        File file = fileChooser.showSaveDialog(owner());
        if (file == null) return;

        busy.set(true);
        setStatus("Exporting " + file.getName(), "status-info");
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                service.exportFullReport(results, file);
                return null;
            }
        };
        task.setOnSucceeded(e -> {
            busy.set(false);
            setStatus("Full report exported to " + file.getName(), "status-ok");
        });
        task.setOnFailed(e -> {
            busy.set(false);
            logger.error("Country report export failed", task.getException());
            Ui.showError(owner(), "Export Full Report",
                    "Could not write " + file.getName() + ". " + message(task.getException()));
            setStatus("Export failed.", "status-error");
        });
        Thread thread = new Thread(task, "country-export");
        thread.setDaemon(true);
        thread.start();
    }

    @FXML
    private void handleClear() {
        loadedFile = null;
        hasFile.set(false);
        analysisResults = null;
        hasResults.set(false);
        selectedFileLabel.setText("None");
        selectedFileLabel.setTooltip(null);
        fyTable.getItems().clear();
        ugpgTable.getItems().clear();
        fyTotalLabel.setText("");
        fyUniqueLabel.setText("");
        ugpgTotalLabel.setText("");
        ugpgUniqueLabel.setText("");
        setStatus("Cleared. Load a file to begin.", "status");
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
