package com.example.app.controller;

import com.example.app.model.MultiSheetModel;
import com.example.app.service.DynamicImportService;
import com.example.app.service.aiUsages.QwenAgentService;
import com.example.app.util.Ui;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TabPane;
import javafx.scene.control.Tooltip;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class MainController {

    private static final Logger logger = LoggerFactory.getLogger(MainController.class);

    // ===== FXML FIELDS =====
    @FXML private TabPane mainTabPane;
    @FXML private Button openFileBtn;
    @FXML private Label filePathLabel;
    @FXML private Label bottomRowCountLabel;
    @FXML private Label bottomColCountLabel;

    // ===== SUB-CONTROLLERS (from fx:include) =====
    @FXML private DataController dataViewController;
    @FXML private ChartController chartViewController;
    @FXML private DashboardController dashboardViewController;
    @FXML private AiChatController aiChatViewController;

    // ===== SERVICES =====
    private final DynamicImportService importService = new DynamicImportService();
    // shared singleton: ONE model in RAM, loaded async — never construct per-controller
    private final QwenAgentService qwenService = QwenAgentService.getInstance();

    /** The file whose database import is in flight, so stale completions are ignored. */
    private File importingFile;

    // ================================================================
    // INITIALIZATION
    // ================================================================

    @FXML
    public void initialize() {
        chartViewController.setDataController(dataViewController);
        chartViewController.setDashboardController(dashboardViewController);
        dashboardViewController.setChartController(chartViewController);
        aiChatViewController.setDataController(dataViewController);

        // Footer counts follow the table
        bottomRowCountLabel.textProperty().bind(dataViewController.footerRowCountProperty());
        bottomColCountLabel.textProperty().bind(dataViewController.footerColumnCountProperty());

        // A reloaded table refreshes the column pickers of the other tabs
        dataViewController.dataVersionProperty().addListener((obs, oldVersion, newVersion) -> {
            chartViewController.onTableDataChanged();
            aiChatViewController.onTableDataChanged();
        });

        if (qwenService.hasCachedData()) {
            aiChatViewController.updateDatabaseStatus(
                    qwenService.getTrackedFileName(),
                    qwenService.getSheetRowCounts()
            );
        }

        // Release the table's writer thread when the window closes
        filePathLabel.sceneProperty().addListener((obs, oldScene, newScene) -> {
            if (newScene != null) {
                newScene.windowProperty().addListener((o, oldWindow, newWindow) -> {
                    if (newWindow != null) {
                        newWindow.setOnHiding(e -> dataViewController.shutdown());
                    }
                });
            }
        });
    }

    public DataController getDataController() {
        return dataViewController;
    }

    // ================================================================
    // FILE IMPORT
    // ================================================================

    @FXML
    private void handleOpenFile() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Data Files", "*.csv", "*.xlsx", "*.xls"));
        File file = fileChooser.showOpenDialog(Ui.ownerOf(mainTabPane));
        if (file == null) return;

        openFileBtn.setDisable(true);
        filePathLabel.setText("Reading " + file.getName());
        filePathLabel.setTooltip(null);

        // Workbook parsing is I/O heavy, so it runs off the FX thread
        Task<MultiSheetModel> importTask = new Task<>() {
            @Override
            protected MultiSheetModel call() throws Exception {
                return importService.importFile(file);
            }
        };
        importTask.setOnSucceeded(e -> {
            openFileBtn.setDisable(false);
            showImportedFile(file, importTask.getValue());
        });
        importTask.setOnFailed(e -> {
            openFileBtn.setDisable(false);
            filePathLabel.setText("No file selected");
            Throwable cause = importTask.getException();
            logger.error("File import error for {}: {}", file.getName(), cause.getMessage(), cause);
            Ui.showError(Ui.ownerOf(mainTabPane), "File Import Error",
                    "Could not read " + file.getName() + ". " + message(cause));
        });

        Thread thread = new Thread(importTask, "file-import");
        thread.setDaemon(true);
        thread.start();
    }

    private void showImportedFile(File file, MultiSheetModel model) {
        filePathLabel.setText(file.getAbsolutePath());
        filePathLabel.setTooltip(new Tooltip(file.getAbsolutePath()));

        List<String> sheetNames = model.getSheetNames();
        if (!sheetNames.isEmpty()) {
            dataViewController.setData(model, sheetNames.getFirst());
        }

        if (aiChatViewController != null) {
            aiChatViewController.notifyFileLoaded(file.getName());
        }
        ingestToDatabase(file);
    }

    private void ingestToDatabase(File file) {
        importingFile = file;
        dataViewController.setBusy(true);

        String name = file.getName().toLowerCase();
        CompletableFuture<Void> ingest = name.endsWith(".csv")
                ? qwenService.ingestCsvToDatabase(file)
                : qwenService.ingestExcelToDatabase(file);

        ingest.whenComplete((unused, error) -> Platform.runLater(() -> {
            if (!file.equals(importingFile)) {
                return; // a newer file was opened meanwhile
            }
            dataViewController.setBusy(false);

            if (error == null && qwenService.hasCachedData()) {
                // Show the SQLite copy so that every row carries its row id
                dataViewController.reloadFromDatabase();
                aiChatViewController.updateDatabaseStatus(
                        qwenService.getTrackedFileName(),
                        qwenService.getSheetRowCounts()
                );
            } else {
                String reason = error != null
                        ? message(error)
                        : "No sheet in the file could be read.";
                Ui.showError(Ui.ownerOf(mainTabPane), "Database Import",
                        "The file is shown in the table but was not imported into the database,"
                                + " so the AI Review tab cannot read it. " + reason);
            }
        }));
    }

    private static String message(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() != null ? root.getMessage() : root.toString();
    }

    // ================================================================
    // TOOL HANDLERS
    // ================================================================

    private void openTool(String resource, String title, double width, double height) {
        Window owner = Ui.ownerOf(mainTabPane);
        try {
            Parent root = Ui.load(resource);
            Stage stage = new Stage();
            stage.setTitle(title);
            stage.initOwner(owner);
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.setScene(Ui.scene(root, width, height));
            stage.showAndWait();
        } catch (Exception e) {
            logger.error("{} error: {}", title, e.getMessage(), e);
            Ui.showError(owner, title, "Could not open " + title + ". " + message(e));
        }
    }

    @FXML
    private void handleRegionMassAdder() {
        openTool("/com/example/app/view/RegionMassAdderView.fxml", "Region Mass Adder", 960, 680);
    }

    @FXML
    private void handleRegionAnalyser() {
        openTool("/com/example/app/view/RegionAnalyserView.fxml", "Region Analyser", 1100, 700);
    }

    @FXML
    private void handleUAListUpdater() {
        openTool("/com/example/app/view/UAListUpdaterView.fxml", "UA List Updater", 1000, 700);
    }

    @FXML
    private void handleCountryAnalyser() {
        openTool("/com/example/app/view/CountryAnalyserView.fxml", "Country Analyser", 1000, 600);
    }
}
