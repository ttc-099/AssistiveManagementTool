package com.example.app.controller;

import com.example.app.service.chartDashboard.DashboardExportService;
import com.example.app.util.Ui;
import javafx.animation.PauseTransition;
import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Node;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.Chart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.PieChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.util.Callback;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Dashboard tab. Items added from Pivot and Charts can be reordered, renamed and exported to PPTX. */
public class DashboardController {

    private static final Logger logger = LoggerFactory.getLogger(DashboardController.class);

    @FXML private VBox dashboardViewRoot;
    @FXML private VBox dashboardContainer;
    @FXML private Label statusBadge;
    @FXML private Button clearBtn;
    @FXML private Button exportBtn;

    public static class DashboardItem {
        private final String type;
        private String title;
        private final Node content;

        public DashboardItem(String type, String title, Node content) {
            this.type = type;
            this.title = title;
            this.content = content;
        }

        public String getType() { return type; }
        public String getTitle() { return title; }
        public Node getContent() { return content; }
    }

    private final ObservableList<DashboardItem> dashboardItems = FXCollections.observableArrayList();
    private final DashboardExportService dashboardExportService = new DashboardExportService();
    private final PauseTransition badgeReset = new PauseTransition(Duration.seconds(3));
    /** True while a PPTX export is running. */
    private final BooleanProperty busy = new SimpleBooleanProperty(false);

    @FXML
    public void initialize() {
        clearBtn.disableProperty().bind(Bindings.or(busy, Bindings.isEmpty(dashboardItems)));
        exportBtn.disableProperty().bind(Bindings.or(busy, Bindings.isEmpty(dashboardItems)));
        badgeReset.setOnFinished(e -> statusBadge.setVisible(false));
        statusBadge.setVisible(false);
        statusBadge.managedProperty().bind(statusBadge.visibleProperty());
        refreshDashboard();
    }

    private Window owner() {
        return Ui.ownerOf(dashboardViewRoot);
    }

    // ===== ADD TO DASHBOARD =====

    /** Adds any table to the dashboard under the given title. */
    public void addTableToDashboard(TableView<?> table, String title) {
        if (table == null || table.getItems().isEmpty()) {
            Ui.showError(owner(), "Add to Dashboard", "Update the table first.");
            return;
        }
        add(new DashboardItem("pivot", title, cloneTable(table)));
    }

    public void addBarChartToDashboard(BarChart<String, Number> barChart, String category, String value, String agg) {
        if (barChart == null || barChart.getData().isEmpty()) {
            Ui.showError(owner(), "Add to Dashboard", "Update the bar chart first.");
            return;
        }
        add(new DashboardItem("barchart", agg + " of " + value + " by " + category, cloneBarChart(barChart)));
    }

    public void addPieChartToDashboard(PieChart pieChart, String category, String value, String agg) {
        if (pieChart == null || pieChart.getData().isEmpty()) {
            Ui.showError(owner(), "Add to Dashboard", "Update the pie chart first.");
            return;
        }
        add(new DashboardItem("piechart", agg + " of " + value + " by " + category, clonePieChart(pieChart)));
    }

    private void add(DashboardItem item) {
        dashboardItems.add(item);
        refreshDashboard();
        showBadge("Added to the dashboard");
    }

    private void showBadge(String text) {
        statusBadge.setText(text);
        statusBadge.setVisible(true);
        badgeReset.playFromStart();
    }

    // ===== CLONE HELPERS =====

    /** Copies columns, cell value factories, row factory, style classes and data. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private TableView<?> cloneTable(TableView<?> original) {
        TableView<Object> table = new TableView<>();
        table.setPrefHeight(250);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        table.getStyleClass().addAll(original.getStyleClass());

        for (TableColumn<?, ?> col : original.getColumns()) {
            copyLeafColumns(table, col, "");
        }

        Callback rowFactory = original.getRowFactory();
        if (rowFactory != null) {
            table.setRowFactory(rowFactory);
        }
        table.setItems(FXCollections.observableArrayList(original.getItems()));
        return table;
    }

    /** Grouped columns are flattened to their leaves, since a slide shows one header row. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void copyLeafColumns(TableView<Object> table, TableColumn<?, ?> column, String parentText) {
        if (!column.getColumns().isEmpty()) {
            for (TableColumn<?, ?> child : column.getColumns()) {
                copyLeafColumns(table, child, column.getText());
            }
            return;
        }
        String text = parentText.isEmpty() ? column.getText() : parentText + " " + column.getText();
        TableColumn<Object, Object> copy = new TableColumn<>(text);
        Callback factory = column.getCellValueFactory();
        if (factory != null) {
            copy.setCellValueFactory(factory);
        }
        copy.getStyleClass().addAll(column.getStyleClass());
        copy.setPrefWidth(column.getPrefWidth());
        table.getColumns().add(copy);
    }

    private BarChart<String, Number> cloneBarChart(BarChart<String, Number> original) {
        CategoryAxis xAxis = new CategoryAxis();
        xAxis.setLabel(original.getXAxis().getLabel());
        NumberAxis yAxis = new NumberAxis();
        yAxis.setLabel(original.getYAxis().getLabel());
        BarChart<String, Number> chart = new BarChart<>(xAxis, yAxis);
        chart.setAnimated(false);
        chart.setPrefHeight(300);
        chart.setLegendVisible(true);

        for (XYChart.Series<String, Number> series : original.getData()) {
            XYChart.Series<String, Number> clonedSeries = new XYChart.Series<>();
            clonedSeries.setName(series.getName());
            for (XYChart.Data<String, Number> data : series.getData()) {
                clonedSeries.getData().add(new XYChart.Data<>(data.getXValue(), data.getYValue()));
            }
            chart.getData().add(clonedSeries);
        }
        chart.setTitle(original.getTitle());
        return chart;
    }

    private PieChart clonePieChart(PieChart original) {
        PieChart chart = new PieChart();
        chart.setAnimated(false);
        chart.setPrefHeight(300);
        chart.setLegendVisible(true);
        for (PieChart.Data data : original.getData()) {
            chart.getData().add(new PieChart.Data(data.getName(), data.getPieValue()));
        }
        chart.setTitle(original.getTitle());
        return chart;
    }

    // ===== DASHBOARD MANAGEMENT =====

    private HBox createHeader(DashboardItem item) {
        HBox header = new HBox(10);
        header.setAlignment(Pos.CENTER_LEFT);

        Label titleLabel = new Label(item.getTitle());
        titleLabel.getStyleClass().add("dashboard-item-title");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button upBtn = new Button("Move Up");
        upBtn.getStyleClass().add("btn-secondary");
        upBtn.setDisable(dashboardItems.indexOf(item) == 0);
        upBtn.setOnAction(e -> move(item, -1));

        Button downBtn = new Button("Move Down");
        downBtn.getStyleClass().add("btn-secondary");
        downBtn.setDisable(dashboardItems.indexOf(item) == dashboardItems.size() - 1);
        downBtn.setOnAction(e -> move(item, 1));

        Button renameBtn = new Button("Rename");
        renameBtn.getStyleClass().add("btn-secondary");
        renameBtn.setOnAction(e -> rename(item));

        Button removeBtn = new Button("Remove");
        removeBtn.getStyleClass().addAll("btn", "btn-danger");
        removeBtn.setOnAction(e -> {
            dashboardItems.remove(item);
            refreshDashboard();
            showBadge("Removed from the dashboard");
        });

        header.getChildren().addAll(titleLabel, spacer, upBtn, downBtn, renameBtn, removeBtn);
        return header;
    }

    private void move(DashboardItem item, int offset) {
        int index = dashboardItems.indexOf(item);
        int target = index + offset;
        if (index < 0 || target < 0 || target >= dashboardItems.size()) return;
        dashboardItems.remove(index);
        dashboardItems.add(target, item);
        refreshDashboard();
    }

    private void rename(DashboardItem item) {
        Ui.askText(owner(), "Rename Dashboard Item", "New title", item.getTitle())
                .filter(text -> !text.isBlank())
                .ifPresent(text -> {
                    item.title = text.trim();
                    refreshDashboard();
                });
    }

    private void refreshDashboard() {
        dashboardContainer.getChildren().clear();

        if (dashboardItems.isEmpty()) {
            Label emptyLabel = new Label("Nothing added yet. Use Add to Dashboard in Pivot and Charts.");
            emptyLabel.setWrapText(true);
            emptyLabel.getStyleClass().add("status");
            dashboardContainer.getChildren().add(emptyLabel);
            return;
        }

        for (DashboardItem item : dashboardItems) {
            VBox itemContainer = new VBox(10);
            itemContainer.getStyleClass().add("dashboard-item");

            Node content = item.getContent();
            if (content instanceof TableView<?> table) {
                table.setPrefHeight(250);
            } else if (content instanceof Chart chart) {
                chart.setPrefHeight(300);
            }

            itemContainer.getChildren().addAll(createHeader(item), content);
            dashboardContainer.getChildren().add(itemContainer);
        }
    }

    // ===== CLEAR DASHBOARD =====

    @FXML
    private void handleClearDashboard() {
        if (dashboardItems.isEmpty()) return;
        if (!Ui.confirm(owner(), "Clear Dashboard", "Remove every item from the dashboard?", "Clear", "Cancel")) {
            return;
        }
        dashboardItems.clear();
        refreshDashboard();
    }

    // ===== EXPORT DASHBOARD =====

    @FXML
    private void handleExportDashboard() {
        if (dashboardItems.isEmpty() || exportBtn.isDisabled()) return;

        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Export Dashboard");
        fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PowerPoint Files", "*.pptx"));
        fileChooser.setInitialFileName("dashboard_export.pptx");
        File file = fileChooser.showSaveDialog(owner());
        if (file == null) return;

        List<DashboardItem> snapshot = new ArrayList<>(dashboardItems);
        busy.set(true);
        showBadge("Exporting the dashboard");

        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                dashboardExportService.exportDashboardToPPTX(snapshot, file);
                return null;
            }
        };
        task.setOnSucceeded(e -> {
            busy.set(false);
            showBadge("Exported to " + file.getName());
        });
        task.setOnFailed(e -> {
            busy.set(false);
            logger.error("Dashboard export failed", task.getException());
            Ui.showError(owner(), "Export Dashboard",
                    "The dashboard could not be written to " + file.getName() + ". " + message(task.getException()));
            statusBadge.setVisible(false);
        });
        Thread thread = new Thread(task, "dashboard-export");
        thread.setDaemon(true);
        thread.start();
    }

    private static String message(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() != null ? root.getMessage() : root.toString();
    }
}
