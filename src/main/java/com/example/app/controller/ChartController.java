package com.example.app.controller;

import com.example.app.db.DatabaseManager;
import com.example.app.service.chartDashboard.PivotDataService;
import com.example.app.service.chartDashboard.PivotDataService.PivotResult;
import com.example.app.service.preset.PresetDataModels.LocalVsInternationalRow;
import com.example.app.service.preset.PresetDataModels.ProgrammeInterestRow;
import com.example.app.service.preset.PresetService;
import com.example.app.service.preset.PresetTableViewBuilder;
import com.example.app.util.Ui;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.PieChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.*;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pivot and Charts tab. A custom pivot fills its own table, a preset fills a
 * separate pane, and the bar and pie charts are updated only by their own
 * Update buttons so their titles always describe their data.
 */
public class ChartController {

    private static final Logger logger = LoggerFactory.getLogger(ChartController.class);

    private static final String VIEW_PIVOT = "Pivot Table";
    private static final String VIEW_PRESET = "Preset Table";
    private static final String VIEW_BAR = "Bar Chart";
    private static final String VIEW_PIE = "Pie Chart";
    private static final String NO_GROUP = "None";
    private static final String PLACEHOLDER = "Choose the fields and click Update";
    private static final int MAX_GROUPS = 12;

    private static final String PRESET_LIV_FY = "Local vs International (FY)";
    private static final String PRESET_LIV_UGPG = "Local vs International (UGPG)";
    private static final String PRESET_PI_FY_MY = "Programme Interests (FY, Malaysian)";
    private static final String PRESET_PI_FY_NON_MY = "Programme Interests (FY, Non-Malaysian)";
    private static final String PRESET_PI_UGPG_MY = "Programme Interests (UGPG, Malaysian)";
    private static final String PRESET_PI_UGPG_NON_MY = "Programme Interests (UGPG, Non-Malaysian)";

    // ===== FXML FIELDS =====
    @FXML private VBox chartViewRoot;
    @FXML private Label statusLabel;
    @FXML private ComboBox<String> viewSelector;

    @FXML private VBox pivotView;
    @FXML private ComboBox<String> pivotRowCombo;
    @FXML private ComboBox<String> pivotValueCombo;
    @FXML private ComboBox<String> pivotAggCombo;
    @FXML private TableView<PivotResult> pivotTable;
    @FXML private TableColumn<PivotResult, String> pivotGroupCol;
    @FXML private TableColumn<PivotResult, Number> pivotValueCol;

    @FXML private VBox presetView;
    @FXML private ComboBox<String> presetSelector;
    @FXML private Button presetBtn;
    @FXML private StackPane presetTableContainer;

    @FXML private VBox barChartView;
    @FXML private ComboBox<String> barChartCategoryCombo;
    @FXML private ComboBox<String> barChartValueCombo;
    @FXML private ComboBox<String> barChartAggCombo;
    @FXML private ComboBox<String> barChartGroupCombo;
    @FXML private BarChart<String, Number> barChart;

    @FXML private VBox pieChartView;
    @FXML private ComboBox<String> pieChartCategoryCombo;
    @FXML private ComboBox<String> pieChartValueCombo;
    @FXML private ComboBox<String> pieChartAggCombo;
    @FXML private PieChart pieChart;

    // ===== STATE =====
    private DashboardController dashboardController;
    private DataController dataController;
    private final PivotDataService pivotService = new PivotDataService();
    private final PresetTableViewBuilder tableBuilder = new PresetTableViewBuilder();
    private PresetService presetService;
    private List<PivotResult> currentPivotResults = List.of();
    private TableView<?> currentPresetTable;
    private String currentPresetTitle = "";

    private record PresetData(ObservableList<LocalVsInternationalRow> localInternational,
                              ObservableList<ProgrammeInterestRow> interests,
                              List<String> decisionCodes) {
    }

    // ===== WIRING =====

    public void setDataController(DataController dataController) {
        this.dataController = dataController;
        DatabaseManager db = dataController != null ? dataController.getDatabaseManager() : null;
        if (db != null) {
            presetService = new PresetService(db);
        }
    }

    public void setDashboardController(DashboardController dashboardController) {
        this.dashboardController = dashboardController;
    }

    public DatabaseManager getDatabaseManager() {
        return dataController != null ? dataController.getDatabaseManager() : null;
    }

    /** Refreshes the column pickers after the table shows a new or reloaded sheet. */
    public void onTableDataChanged() {
        if (dataController == null) return;
        updateComboboxes(new ArrayList<>(dataController.getCurrentHeaders()));
        if (presetService == null && dataController.getDatabaseManager() != null) {
            presetService = new PresetService(dataController.getDatabaseManager());
        }
    }

    public void updateComboboxes(List<String> headers) {
        pivotRowCombo.getItems().setAll(headers);
        pivotValueCombo.getItems().setAll(headers);
        barChartCategoryCombo.getItems().setAll(headers);
        barChartValueCombo.getItems().setAll(headers);
        barChartGroupCombo.getItems().setAll(headers);
        barChartGroupCombo.getItems().add(0, NO_GROUP);
        pieChartCategoryCombo.getItems().setAll(headers);
        pieChartValueCombo.getItems().setAll(headers);

        if (!headers.isEmpty()) {
            pivotRowCombo.getSelectionModel().select(0);
            pivotValueCombo.getSelectionModel().select(Math.min(1, headers.size() - 1));
            barChartCategoryCombo.getSelectionModel().select(0);
            barChartValueCombo.getSelectionModel().select(Math.min(1, headers.size() - 1));
            barChartGroupCombo.getSelectionModel().select(NO_GROUP);
            pieChartCategoryCombo.getSelectionModel().select(0);
            pieChartValueCombo.getSelectionModel().select(Math.min(1, headers.size() - 1));
        }
    }

    public List<PivotResult> getCurrentPivotResults() {
        return currentPivotResults;
    }

    public TableView<PivotResult> getPivotTable() {
        return pivotTable;
    }

    public BarChart<String, Number> getBarChart() {
        return barChart;
    }

    public PieChart getPieChart() {
        return pieChart;
    }

    // ===== INITIALIZATION =====

    @FXML
    public void initialize() {
        List<String> aggregations = List.of("Count", "Sum", "Average", "Min", "Max");
        pivotAggCombo.getItems().setAll("Count", "Sum", "Average");
        barChartAggCombo.getItems().setAll(aggregations);
        pieChartAggCombo.getItems().setAll(aggregations);
        pivotAggCombo.getSelectionModel().select("Count");
        barChartAggCombo.getSelectionModel().select("Count");
        pieChartAggCombo.getSelectionModel().select("Count");

        pivotGroupCol.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(
                label(d.getValue() == null ? null : d.getValue().getGroup())));
        pivotValueCol.setCellValueFactory(d -> new javafx.beans.property.SimpleObjectProperty<>(
                d.getValue() == null ? null : d.getValue().getValue()));
        pivotValueCol.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(Number item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : formatNumber(item));
            }
        });

        viewSelector.getItems().setAll(VIEW_PIVOT, VIEW_PRESET, VIEW_BAR, VIEW_PIE);
        viewSelector.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> switchView(newVal));

        presetSelector.getItems().setAll(
                PRESET_LIV_FY, PRESET_LIV_UGPG,
                PRESET_PI_FY_MY, PRESET_PI_FY_NON_MY,
                PRESET_PI_UGPG_MY, PRESET_PI_UGPG_NON_MY);
        presetSelector.getSelectionModel().selectFirst();

        barChart.setAnimated(false);
        pieChart.setAnimated(false);
        pieChart.setLabelLineLength(12);
        barChart.setTitle(PLACEHOLDER);
        pieChart.setTitle(PLACEHOLDER);
        formatAxis((NumberAxis) barChart.getYAxis());

        switchView(VIEW_PIVOT);
        setStatus("", "status");
    }

    /** Tick labels keep their decimals when the range is small. */
    private static void formatAxis(NumberAxis axis) {
        axis.setTickLabelFormatter(new NumberAxis.DefaultFormatter(axis) {
            @Override
            public String toString(Number object) {
                if (object == null) return "";
                double value = object.doubleValue();
                if (Math.abs(value) >= 1000) {
                    return String.format(Locale.US, "%.0fK", value / 1000.0);
                }
                if (Math.abs(value - Math.rint(value)) < 1e-9) {
                    return String.format(Locale.US, "%.0f", value);
                }
                return String.format(Locale.US, "%.1f", value);
            }
        });
    }

    private static String formatNumber(Number number) {
        if (number == null) return "";
        double value = number.doubleValue();
        if (Math.abs(value - Math.rint(value)) < 1e-9) {
            return String.format(Locale.US, "%.0f", value);
        }
        return String.format(Locale.US, "%.2f", value);
    }

    /** Blank group names would otherwise print as null. */
    private static String label(String value) {
        return value == null || value.isBlank() ? "(blank)" : value;
    }

    private static double valueOf(PivotResult result) {
        return result.getValue() != null ? result.getValue() : 0;
    }

    private void setStatus(String text, String styleClass) {
        statusLabel.setText(text);
        statusLabel.getStyleClass().setAll("status", styleClass);
    }

    private void showError(String title, String content) {
        Ui.showError(Ui.ownerOf(chartViewRoot), title, content);
    }

    // ================================================================
    // ===== VIEW SWITCHER =====
    // ================================================================

    private void switchView(String view) {
        boolean pivot = VIEW_PIVOT.equals(view);
        boolean preset = VIEW_PRESET.equals(view);
        boolean bar = VIEW_BAR.equals(view);
        boolean pie = VIEW_PIE.equals(view);
        show(pivotView, pivot);
        show(presetView, preset);
        show(barChartView, bar);
        show(pieChartView, pie);
    }

    private static void show(VBox pane, boolean visible) {
        pane.setVisible(visible);
        pane.setManaged(visible);
    }

    // ================================================================
    // ===== PRESETS (separate pane, read from SQLite off the FX thread) =====
    // ================================================================

    @FXML
    private void handlePreset() {
        if (presetService == null && dataController != null && dataController.getDatabaseManager() != null) {
            presetService = new PresetService(dataController.getDatabaseManager());
        }
        if (presetService == null) {
            showError("Preset Table", "Open a workbook first. Presets read the SQLite copy of the imported data.");
            return;
        }
        String selected = presetSelector.getValue();
        if (selected == null || presetBtn.isDisabled()) return;

        presetBtn.setDisable(true);
        setStatus("Running " + selected, "status-info");

        PresetService presets = presetService;
        Task<PresetData> task = new Task<>() {
            @Override
            protected PresetData call() {
                return switch (selected) {
                    case PRESET_LIV_FY -> new PresetData(presets.getLocalVsInternationalFY(), null, null);
                    case PRESET_LIV_UGPG -> new PresetData(presets.getLocalVsInternationalUGPG(), null, null);
                    case PRESET_PI_FY_MY -> new PresetData(null, presets.getProgrammeInterestsFY("Malaysian"),
                            presets.getDecisionCodes());
                    case PRESET_PI_FY_NON_MY -> new PresetData(null, presets.getProgrammeInterestsFY("Non Malaysian"),
                            presets.getDecisionCodes());
                    case PRESET_PI_UGPG_MY -> new PresetData(null, presets.getProgrammeInterestsUGPG("Malaysian"),
                            presets.getDecisionCodes());
                    case PRESET_PI_UGPG_NON_MY -> new PresetData(null,
                            presets.getProgrammeInterestsUGPG("Non Malaysian"), presets.getDecisionCodes());
                    default -> throw new IllegalArgumentException("Unknown preset " + selected);
                };
            }
        };
        task.setOnSucceeded(e -> {
            presetBtn.setDisable(false);
            PresetData data = task.getValue();
            TableView<?> table = data.localInternational() != null
                    ? tableBuilder.buildLIVTableView(data.localInternational(), selected)
                    : tableBuilder.buildPITableView(data.interests(), data.decisionCodes(), selected);
            showPresetTable(table, selected);
            setStatus(selected + " loaded with " + table.getItems().size() + " rows.", "status-ok");
        });
        task.setOnFailed(e -> {
            presetBtn.setDisable(false);
            logger.error("Preset {} failed", selected, task.getException());
            showError("Preset Table", "The preset could not run. " + message(task.getException()));
            setStatus("Preset failed.", "status-error");
        });
        Thread thread = new Thread(task, "preset-query");
        thread.setDaemon(true);
        thread.start();
    }

    /** Preset tables live in their own pane so the custom pivot table is never replaced. */
    private void showPresetTable(TableView<?> table, String title) {
        currentPresetTable = table;
        currentPresetTitle = title;
        VBox.setVgrow(table, Priority.ALWAYS);
        presetTableContainer.getChildren().setAll(table);
        viewSelector.getSelectionModel().select(VIEW_PRESET);
    }

    @FXML
    private void handleAddPresetToDashboard() {
        if (dashboardController == null || currentPresetTable == null || currentPresetTable.getItems().isEmpty()) {
            showError("Add to Dashboard", "Show a preset first.");
            return;
        }
        dashboardController.addTableToDashboard(currentPresetTable, currentPresetTitle);
    }

    // ================================================================
    // ===== PIVOT TABLE =====
    // ================================================================

    private List<Map<String, String>> requireRows() {
        var filtered = dataController == null ? null : dataController.getFilteredData();
        if (filtered == null || filtered.isEmpty()) {
            showError("No Data", "Open a workbook first. Use Open File in the toolbar.");
            return null;
        }
        return new ArrayList<>(filtered);
    }

    @FXML
    private void handleUpdatePivot() {
        List<Map<String, String>> rows = requireRows();
        if (rows == null) return;

        String rowGroup = pivotRowCombo.getValue();
        String valueColumn = pivotValueCombo.getValue();
        String aggregation = pivotAggCombo.getValue();
        if (rowGroup == null || valueColumn == null || aggregation == null) {
            showError("Pivot Table", "Choose Rows, Values and Aggregation.");
            return;
        }

        try {
            currentPivotResults = pivotService.calculatePivot(rows, rowGroup, valueColumn, aggregation);
            pivotTable.getItems().setAll(currentPivotResults);
            setStatus("Pivot updated with " + currentPivotResults.size() + " groups.", "status-ok");
        } catch (Exception e) {
            logger.error("Pivot failed", e);
            showError("Pivot Table", "The pivot could not be calculated. " + message(e));
        }
    }

    @FXML
    private void handleClearPivot() {
        currentPivotResults = List.of();
        pivotTable.getItems().clear();
        pivotRowCombo.getSelectionModel().clearSelection();
        pivotValueCombo.getSelectionModel().clearSelection();
        setStatus("Pivot cleared.", "status");
    }

    @FXML
    private void handleAddPivotToDashboard() {
        if (dashboardController == null || pivotTable.getItems().isEmpty()) {
            showError("Add to Dashboard", "Update the pivot table first.");
            return;
        }
        dashboardController.addTableToDashboard(pivotTable,
                "Pivot Table, " + pivotRowCombo.getValue() + " by " + pivotValueCombo.getValue()
                        + " (" + pivotAggCombo.getValue() + ")");
    }

    // ================================================================
    // ===== BAR CHART =====
    // ================================================================

    @FXML
    private void handleUpdateBarChart() {
        List<Map<String, String>> rows = requireRows();
        if (rows == null) return;

        String category = barChartCategoryCombo.getValue();
        String value = barChartValueCombo.getValue();
        String aggregation = barChartAggCombo.getValue();
        String groupBy = barChartGroupCombo.getValue();
        if (category == null || value == null || aggregation == null) {
            showError("Bar Chart", "Choose Category, Value and Aggregation.");
            return;
        }

        try {
            barChart.getData().clear();
            if (groupBy != null && !NO_GROUP.equals(groupBy) && !groupBy.equals(category)) {
                List<XYChart.Series<String, Number>> groups = groupedSeries(rows, category, value, aggregation, groupBy);
                int shown = Math.min(groups.size(), MAX_GROUPS);
                barChart.getData().addAll(groups.subList(0, shown));
                barChart.setTitle(aggregation + " of " + value + " by " + category + " and " + groupBy);
                String note = shown < groups.size() ? ", " + shown + " of " + groups.size() + " groups shown" : "";
                setStatus("Bar chart updated with " + shown + " series" + note + ".", "status-ok");
            } else {
                barChart.getData().add(singleSeries(rows, category, value, aggregation));
                barChart.setTitle(aggregation + " of " + value + " by " + category);
                setStatus("Bar chart updated with " + barChart.getData().get(0).getData().size() + " bars.",
                        "status-ok");
            }
            ((CategoryAxis) barChart.getXAxis()).setCategories(FXCollections.observableArrayList(categories(barChart)));
        } catch (Exception e) {
            logger.error("Bar chart failed", e);
            showError("Bar Chart", "The chart could not be drawn. " + message(e));
        }
    }

    private XYChart.Series<String, Number> singleSeries(List<Map<String, String>> rows, String category,
                                                        String value, String aggregation) {
        XYChart.Series<String, Number> series = new XYChart.Series<>();
        series.setName(aggregation + " of " + value);
        for (PivotResult result : pivotService.calculatePivot(rows, category, value, aggregation)) {
            series.getData().add(new XYChart.Data<>(label(result.getGroup()), valueOf(result)));
        }
        return series;
    }

    /** One series per value of the group column, each pivoted by the category column. */
    private List<XYChart.Series<String, Number>> groupedSeries(List<Map<String, String>> rows, String category,
                                                               String value, String aggregation, String groupBy) {
        Map<String, List<Map<String, String>>> byGroup = new LinkedHashMap<>();
        for (Map<String, String> row : rows) {
            byGroup.computeIfAbsent(label(row.get(groupBy)), k -> new ArrayList<>()).add(row);
        }

        List<XYChart.Series<String, Number>> groups = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, String>>> entry : byGroup.entrySet()) {
            XYChart.Series<String, Number> series = new XYChart.Series<>();
            series.setName(entry.getKey());
            for (PivotResult result : pivotService.calculatePivot(entry.getValue(), category, value, aggregation)) {
                series.getData().add(new XYChart.Data<>(label(result.getGroup()), valueOf(result)));
            }
            groups.add(series);
        }
        return groups;
    }

    /** Every category in first-seen order so bars line up across series. */
    private static List<String> categories(BarChart<String, Number> chart) {
        List<String> categories = new ArrayList<>();
        for (XYChart.Series<String, Number> series : chart.getData()) {
            for (XYChart.Data<String, Number> data : series.getData()) {
                if (!categories.contains(data.getXValue())) {
                    categories.add(data.getXValue());
                }
            }
        }
        return categories;
    }

    @FXML
    private void handleClearBarChart() {
        barChartCategoryCombo.getSelectionModel().clearSelection();
        barChartValueCombo.getSelectionModel().clearSelection();
        barChartGroupCombo.getSelectionModel().select(NO_GROUP);
        barChart.getData().clear();
        barChart.setTitle(PLACEHOLDER);
        setStatus("Bar chart cleared.", "status");
    }

    @FXML
    private void handleAddBarChartToDashboard() {
        if (dashboardController == null || barChart.getData().isEmpty()) {
            showError("Add to Dashboard", "Update the bar chart first.");
            return;
        }
        dashboardController.addBarChartToDashboard(barChart, barChartCategoryCombo.getValue(),
                barChartValueCombo.getValue(), barChartAggCombo.getValue());
    }

    // ================================================================
    // ===== PIE CHART =====
    // ================================================================

    @FXML
    private void handleUpdatePieChart() {
        List<Map<String, String>> rows = requireRows();
        if (rows == null) return;

        String category = pieChartCategoryCombo.getValue();
        String value = pieChartValueCombo.getValue();
        String aggregation = pieChartAggCombo.getValue();
        if (category == null || value == null || aggregation == null) {
            showError("Pie Chart", "Choose Category, Value and Aggregation.");
            return;
        }

        try {
            ObservableList<PieChart.Data> slices = FXCollections.observableArrayList();
            for (PivotResult result : pivotService.calculatePivot(rows, category, value, aggregation)) {
                if (valueOf(result) > 0) {
                    slices.add(new PieChart.Data(label(result.getGroup()), valueOf(result)));
                }
            }
            pieChart.setData(slices);
            pieChart.setTitle(aggregation + " of " + value + " by " + category);
            setStatus("Pie chart updated with " + slices.size() + " slices.", "status-ok");
        } catch (Exception e) {
            logger.error("Pie chart failed", e);
            showError("Pie Chart", "The chart could not be drawn. " + message(e));
        }
    }

    @FXML
    private void handleClearPieChart() {
        pieChartCategoryCombo.getSelectionModel().clearSelection();
        pieChartValueCombo.getSelectionModel().clearSelection();
        pieChart.getData().clear();
        pieChart.setTitle(PLACEHOLDER);
        setStatus("Pie chart cleared.", "status");
    }

    @FXML
    private void handleAddPieChartToDashboard() {
        if (dashboardController == null || pieChart.getData().isEmpty()) {
            showError("Add to Dashboard", "Update the pie chart first.");
            return;
        }
        dashboardController.addPieChartToDashboard(pieChart, pieChartCategoryCombo.getValue(),
                pieChartValueCombo.getValue(), pieChartAggCombo.getValue());
    }

    private static String message(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() != null ? root.getMessage() : root.toString();
    }
}
