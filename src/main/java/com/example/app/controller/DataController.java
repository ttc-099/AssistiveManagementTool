package com.example.app.controller;

import com.example.app.db.DatabaseManager;
import com.example.app.db.DatabaseSetupService;
import com.example.app.model.FilterStateRegistry;
import com.example.app.model.MultiSheetModel;
import com.example.app.service.aiUsages.QwenAgentService;
import com.example.app.util.Ui;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.concurrent.Task;
import javafx.css.PseudoClass;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.util.Callback;
import javafx.util.Duration;
import org.controlsfx.control.CheckComboBox;
import org.controlsfx.control.CheckListView;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;

/**
 * Table tab. Rows come from the imported workbook, and from the SQLite copy
 * once the file has been ingested, so that every row carries its _row_id and
 * edits are written back to the database.
 */
public class DataController {

    /** Key under which the SQLite row id is stored in each row map. */
    public static final String ROW_ID_KEY = "_row_id";

    private static final String SAVE_OK = "#1b6b3a";
    private static final String SAVE_ERROR = "#b02a37";
    private static final String SAVE_BUSY = "#5a6268";
    private static final PseudoClass MODIFIED = PseudoClass.getPseudoClass("modified");

    // ===== FXML FIELDS =====
    @FXML private CheckComboBox<String> columnSelector;
    @FXML private DatePicker startDatePicker;
    @FXML private DatePicker endDatePicker;
    @FXML private TextField searchField;
    @FXML private TableView<Map<String, String>> dataTable;
    @FXML private Label rowCountLabel;
    @FXML private Label colCountLabel;
    @FXML private ComboBox<String> sheetSelector;
    @FXML private Label sheetStatusLabel;
    @FXML private Label rowStatusLabel;
    @FXML private Label colStatusLabel;
    @FXML private Label statusLabel;
    @FXML private Label saveStatusLabel;
    @FXML private CheckBox selectAllColumnsCheckBox;
    @FXML private Button refreshBtn;

    // ===== STATE =====
    private MultiSheetModel multiSheetModel;
    private String currentSheet;
    private List<String> currentHeaders = List.of();
    private ObservableList<Map<String, String>> masterData = FXCollections.observableArrayList();
    private FilteredList<Map<String, String>> filteredData;
    private SortedList<Map<String, String>> sortedData;
    private final FilterStateRegistry filterRegistry = new FilterStateRegistry();
    private final Map<String, Predicate<Map<String, String>>> uniquePredicates = new HashMap<>();
    private final Set<String> modifiedRowIds = new HashSet<>();

    private DatabaseManager dbManager;
    /** Single writer for cell edits. Daemon threads keep the JVM exit clean. */
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "data-db-writer");
        t.setDaemon(true);
        return t;
    });

    private boolean isUpdatingColumns = false;
    private boolean isPasting = false;
    private boolean isEditingEnabled = true;
    private final Clipboard systemClipboard = Clipboard.getSystemClipboard();

    private final PauseTransition statusReset = new PauseTransition(Duration.seconds(4));
    private final PauseTransition searchDelay = new PauseTransition(Duration.millis(300));
    private String statusBaseline = "";

    // ===== OBSERVABLE STATE FOR OTHER TABS =====
    private final IntegerProperty dataVersion = new SimpleIntegerProperty(0);
    private final BooleanProperty busy = new SimpleBooleanProperty(false);
    private final StringProperty footerRowCount = new SimpleStringProperty("0 rows");
    private final StringProperty footerColumnCount = new SimpleStringProperty("0 columns");

    // ================================================================
    // PUBLIC API
    // ================================================================

    public void setData(MultiSheetModel model, String sheetName) {
        this.multiSheetModel = model;
        modifiedRowIds.clear();
        if (saveStatusLabel != null) saveStatusLabel.setText("");

        if (model != null && sheetName != null) {
            isUpdatingColumns = true;
            try {
                sheetSelector.getItems().setAll(model.getSheetNames());
                sheetSelector.getSelectionModel().select(sheetName);
            } finally {
                isUpdatingColumns = false;
            }
            loadSheet(sheetName);
        }
    }

    public FilteredList<Map<String, String>> getFilteredData() {
        return filteredData;
    }

    public MultiSheetModel getMultiSheetModel() {
        return multiSheetModel;
    }

    public String getCurrentSheet() {
        return currentSheet;
    }

    /** Column names of the sheet currently shown, without the row id. */
    public List<String> getCurrentHeaders() {
        return currentHeaders;
    }

    public TableView<Map<String, String>> getDataTable() {
        return dataTable;
    }

    public DatabaseManager getDatabaseManager() {
        return dbManager;
    }

    public void setDatabaseManager(DatabaseManager dbManager) {
        this.dbManager = dbManager;
    }

    public void setEditingEnabled(boolean enabled) {
        this.isEditingEnabled = enabled;
        dataTable.setEditable(enabled);
    }

    /** Increments every time the table shows a new or reloaded sheet. */
    public IntegerProperty dataVersionProperty() {
        return dataVersion;
    }

    /** True while a sheet is being read from SQLite. */
    public BooleanProperty busyProperty() {
        return busy;
    }

    public void setBusy(boolean value) {
        busy.set(value);
    }

    /** Row count after filters, for the main window footer. */
    public StringProperty footerRowCountProperty() {
        return footerRowCount;
    }

    /** Number of visible columns, for the main window footer. */
    public StringProperty footerColumnCountProperty() {
        return footerColumnCount;
    }

    /** Releases the writer thread when the main window closes. */
    public void shutdown() {
        dbExecutor.shutdownNow();
    }

    // ================================================================
    // INITIALIZATION
    // ================================================================

    @FXML
    public void initialize() {
        columnSelector.getCheckModel().getCheckedItems().addListener((ListChangeListener<String>) c -> {
            if (!isUpdatingColumns) {
                updateTableColumns();
                updateMetadataLabels();
                updateSelectAllCheckBox();
            }
        });

        startDatePicker.valueProperty().addListener((obs, oldVal, newVal) -> applyGlobalFilters());
        endDatePicker.valueProperty().addListener((obs, oldVal, newVal) -> applyGlobalFilters());

        // Debounce typing so each keystroke does not refilter the whole sheet
        searchField.textProperty().addListener((obs, oldVal, newVal) -> {
            searchDelay.stop();
            searchDelay.playFromStart();
        });
        searchDelay.setOnFinished(e -> applyGlobalFilters());

        sheetSelector.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (newVal != null && !newVal.equals(oldVal) && !isUpdatingColumns) {
                handleSheetChange();
            }
        });

        dataTable.setPlaceholder(new Label("No data loaded. Use Open File to begin."));
        setupEditableTable();
        setupKeyboardShortcuts();

        if (dbManager == null) {
            dbManager = qwenDatabase();
        }
        if (refreshBtn != null) {
            refreshBtn.disableProperty().bind(busy);
        }
        dataTable.disableProperty().bind(busy);

        if (selectAllColumnsCheckBox != null) {
            selectAllColumnsCheckBox.setSelected(true);
            selectAllColumnsCheckBox.setOnAction(e -> handleSelectAllColumns());
        }

        statusReset.setOnFinished(e -> setStatusText(statusBaseline));
    }

    private static DatabaseManager qwenDatabase() {
        try {
            return QwenAgentService.getInstance().getDatabaseManager();
        } catch (Exception e) {
            return null;
        }
    }

    // ================================================================
    // SELECT ALL / DESELECT ALL COLUMNS
    // ================================================================

    private void handleSelectAllColumns() {
        if (selectAllColumnsCheckBox == null || columnSelector == null) return;

        if (selectAllColumnsCheckBox.isSelected()) {
            columnSelector.getCheckModel().checkAll();
        } else {
            columnSelector.getCheckModel().clearChecks();
        }
    }

    private void updateSelectAllCheckBox() {
        if (selectAllColumnsCheckBox == null || columnSelector == null) return;

        int totalItems = columnSelector.getItems().size();
        int checkedItems = columnSelector.getCheckModel().getCheckedItems().size();

        if (totalItems == 0 || checkedItems == 0) {
            selectAllColumnsCheckBox.setIndeterminate(false);
            selectAllColumnsCheckBox.setSelected(false);
        } else if (checkedItems == totalItems) {
            selectAllColumnsCheckBox.setIndeterminate(false);
            selectAllColumnsCheckBox.setSelected(true);
        } else {
            selectAllColumnsCheckBox.setIndeterminate(true);
        }
    }

    // ================================================================
    // CELL EDITING
    // ================================================================

    private void setupEditableTable() {
        dataTable.setEditable(true);
        dataTable.getSelectionModel().setCellSelectionEnabled(true);
        dataTable.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
    }

    /** The data key of a column. Headers keep their text, the key is stored in userData. */
    private static String keyOf(TableColumn<Map<String, String>, ?> column) {
        Object key = column.getUserData();
        return key instanceof String s ? s : column.getText();
    }

    private Callback<TableColumn<Map<String, String>, String>, TableCell<Map<String, String>, String>>
    createEditableCellFactory() {
        return column -> new TableCell<>() {
            private final TextField textField = new TextField();

            {
                textField.setOnAction(e -> commitFromEditor());
                textField.focusedProperty().addListener((obs, oldVal, newVal) -> {
                    if (!newVal && isEditing()) {
                        commitFromEditor();
                    }
                });
                textField.setOnKeyPressed(event -> {
                    if (event.getCode() == KeyCode.ESCAPE) {
                        cancelEdit();
                        event.consume();
                    } else if (event.getCode() == KeyCode.TAB) {
                        commitFromEditor();
                        TableView<Map<String, String>> table = getTableView();
                        int col = table.getColumns().indexOf(getTableColumn());
                        if (event.isShiftDown()) {
                            if (col > 0) table.getSelectionModel().selectLeftCell();
                        } else if (col < table.getColumns().size() - 1) {
                            table.getSelectionModel().selectRightCell();
                        }
                        event.consume();
                    } else if (event.getCode() == KeyCode.ENTER) {
                        commitFromEditor();
                        if (event.isShiftDown()) {
                            getTableView().getSelectionModel().selectAboveCell();
                        } else {
                            getTableView().getSelectionModel().selectBelowCell();
                        }
                        event.consume();
                    }
                });
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    pseudoClassStateChanged(MODIFIED, false);
                } else {
                    setText(item);
                    Map<String, String> row = getTableRow() != null ? getTableRow().getItem() : null;
                    boolean modified = row != null && modifiedRowIds.contains(row.get(ROW_ID_KEY));
                    pseudoClassStateChanged(MODIFIED, modified);
                }
            }

            @Override
            public void startEdit() {
                if (!isEditingEnabled) return;
                super.startEdit();
                textField.setText(getItem() != null ? getItem() : "");
                setText(null);
                setGraphic(textField);
                textField.requestFocus();
                textField.selectAll();
            }

            @Override
            public void cancelEdit() {
                super.cancelEdit();
                setGraphic(null);
            }

            @Override
            public void commitEdit(String newValue) {
                super.commitEdit(newValue);
                setGraphic(null);
                updateCellInMasterData(newValue != null ? newValue : "");
            }

            private void commitFromEditor() {
                if (!isEditing()) return;
                commitEdit(textField.getText());
            }

            private void updateCellInMasterData(String newValue) {
                Map<String, String> row = getTableRow() != null ? getTableRow().getItem() : null;
                if (row == null || getTableColumn() == null) return;

                String columnKey = keyOf(getTableColumn());
                String oldVal = row.get(columnKey);
                if (Objects.equals(oldVal, newValue)) return;

                row.put(columnKey, newValue);
                String rowId = row.get(ROW_ID_KEY);
                if (rowId != null) {
                    modifiedRowIds.add(rowId);
                    saveCellEdits(List.of(Map.of("id", rowId, "col", columnKey, "val", newValue)));
                }
                getTableView().refresh();
            }
        };
    }

    // ================================================================
    // COPY / PASTE (only when the table itself has focus)
    // ================================================================

    private void setupKeyboardShortcuts() {
        dataTable.setOnKeyPressed(event -> {
            // Keys typed inside the cell editor belong to the editor.
            if (dataTable.getEditingCell() != null) return;

            if (event.isControlDown() && event.getCode() == KeyCode.C) {
                if (!dataTable.getSelectionModel().getSelectedCells().isEmpty()) {
                    handleCopy();
                    event.consume();
                }
                return;
            }
            if (event.isControlDown() && event.getCode() == KeyCode.V) {
                if (!dataTable.getSelectionModel().getSelectedCells().isEmpty()) {
                    handlePaste();
                    event.consume();
                }
                return;
            }
            if (isEditingEnabled && !event.isControlDown() && !event.isAltDown() && !event.isShiftDown()
                    && (event.getCode().isLetterKey() || event.getCode().isDigitKey() || event.getCode() == KeyCode.SPACE)) {
                TablePosition<Map<String, String>, ?> pos = dataTable.getFocusModel().getFocusedCell();
                if (pos != null && pos.getTableColumn() != null && pos.getRow() >= 0) {
                    dataTable.edit(pos.getRow(), pos.getTableColumn());
                    event.consume();
                }
            }
        });
    }

    @FXML
    private void handleCopy() {
        ObservableList<TablePosition> selectedCells = dataTable.getSelectionModel().getSelectedCells();
        if (selectedCells.isEmpty()) {
            showStatusMessage("No cells selected to copy");
            return;
        }

        StringBuilder clipboardContent = new StringBuilder();
        int currentRow = -1;

        List<TablePosition> sortedCells = new ArrayList<>(selectedCells);
        sortedCells.sort((a, b) -> {
            if (a.getRow() != b.getRow()) return Integer.compare(a.getRow(), b.getRow());
            return Integer.compare(a.getColumn(), b.getColumn());
        });

        int copied = 0;
        for (TablePosition pos : sortedCells) {
            int row = pos.getRow();
            int col = pos.getColumn();
            if (row < 0 || row >= dataTable.getItems().size() || col < 0 || col >= dataTable.getColumns().size()) {
                continue;
            }
            if (row != currentRow && currentRow != -1) {
                clipboardContent.append("\n");
            }
            currentRow = row;

            String value = dataTable.getItems().get(row).getOrDefault(keyOf(dataTable.getColumns().get(col)), "");
            if (copied > 0 && clipboardContent.charAt(clipboardContent.length() - 1) != '\n') {
                clipboardContent.append("\t");
            }
            clipboardContent.append(value);
            copied++;
        }

        if (copied == 0) {
            showStatusMessage("No cells selected to copy");
            return;
        }

        ClipboardContent content = new ClipboardContent();
        content.putString(clipboardContent.toString());
        systemClipboard.setContent(content);

        showStatusMessage("Copied " + copied + " cell" + (copied == 1 ? "" : "s"));
    }

    @FXML
    private void handlePaste() {
        if (isPasting) return;
        isPasting = true;

        try {
            if (!systemClipboard.hasString()) {
                showStatusMessage("Clipboard is empty or does not contain text");
                return;
            }

            String clipboardText = systemClipboard.getString();
            if (clipboardText == null || clipboardText.trim().isEmpty()) {
                showStatusMessage("Clipboard is empty");
                return;
            }

            ObservableList<TablePosition> selectedCells = dataTable.getSelectionModel().getSelectedCells();
            if (selectedCells.isEmpty()) {
                showStatusMessage("Select cells to paste into");
                return;
            }

            String[] rows = clipboardText.split("\\R", -1);
            String[][] values = new String[rows.length][];
            int maxCols = 0;
            for (int i = 0; i < rows.length; i++) {
                values[i] = rows[i].split("\t", -1);
                maxCols = Math.max(maxCols, values[i].length);
            }

            TablePosition anchor = selectedCells.get(0);
            int startRow = anchor.getRow();
            int startCol = anchor.getColumn();
            int totalColumns = dataTable.getColumns().size();
            if (startRow < 0 || startCol < 0 || startCol >= totalColumns) {
                showStatusMessage("Select a cell to paste into");
                return;
            }

            List<Map<String, Object>> batch = new ArrayList<>();
            int pastedRows = 0;
            int pastedCells = 0;

            if (selectedCells.size() > 1 && values.length == 1 && values[0].length == 1) {
                // One value filled into every selected cell
                String value = values[0][0];
                for (TablePosition pos : selectedCells) {
                    if (pos.getRow() < 0 || pos.getRow() >= dataTable.getItems().size()
                            || pos.getColumn() < 0 || pos.getColumn() >= totalColumns) {
                        continue;
                    }
                    pastedCells += applyCellValue(dataTable.getItems().get(pos.getRow()),
                            keyOf(dataTable.getColumns().get(pos.getColumn())), value, batch) ? 1 : 0;
                }
                showStatusMessage("Filled " + pastedCells + " cell" + (pastedCells == 1 ? "" : "s"));
            } else {
                List<TablePosition> sortedSelection = new ArrayList<>(selectedCells);
                sortedSelection.sort((pos1, pos2) -> {
                    int rowCompare = Integer.compare(pos1.getRow(), pos2.getRow());
                    if (rowCompare != 0) return rowCompare;
                    return Integer.compare(pos1.getColumn(), pos2.getColumn());
                });
                startRow = sortedSelection.get(0).getRow();
                startCol = sortedSelection.get(0).getColumn();
                int pasteCols = Math.min(maxCols, totalColumns - startCol);

                for (int r = 0; r < values.length && r + startRow < dataTable.getItems().size(); r++) {
                    Map<String, String> rowData = dataTable.getItems().get(r + startRow);
                    if (rowData == null) continue;

                    String[] rowValues = values[r];
                    int colsToPaste = Math.min(rowValues.length, pasteCols);
                    boolean rowChanged = false;
                    for (int c = 0; c < colsToPaste; c++) {
                        String value = rowValues[c] != null ? rowValues[c] : "";
                        rowChanged |= applyCellValue(rowData, keyOf(dataTable.getColumns().get(startCol + c)), value, batch);
                    }
                    if (rowChanged) pastedRows++;
                }
                showStatusMessage("Pasted " + pastedRows + " row" + (pastedRows == 1 ? "" : "s")
                        + ", " + batch.size() + " cell" + (batch.size() == 1 ? "" : "s"));
            }

            if (!batch.isEmpty()) {
                saveCellEdits(batch);
            } else {
                showStatusMessage("No changes to save, the values already match");
            }
            dataTable.refresh();

        } catch (Exception e) {
            showStatusMessage("Error pasting data. " + e.getMessage());
            dataTable.refresh();
        } finally {
            isPasting = false;
        }
    }

    /** Writes one value into the row and records the edit for the database. */
    private boolean applyCellValue(Map<String, String> rowData, String columnKey, String value,
                                   List<Map<String, Object>> batch) {
        if (rowData == null || columnKey == null || ROW_ID_KEY.equals(columnKey)) return false;
        if (Objects.equals(rowData.get(columnKey), value)) return false;

        rowData.put(columnKey, value);
        String rowId = rowData.get(ROW_ID_KEY);
        if (rowId != null) {
            modifiedRowIds.add(rowId);
            batch.add(Map.of("id", rowId, "col", columnKey, "val", value));
        }
        return true;
    }

    // ================================================================
    // DATABASE SYNC
    // ================================================================

    /**
     * Writes cell edits to SQLite on the writer thread. Each map holds
     * id (the _row_id), col (the column key) and val (the new value).
     * The future completes once the transaction has committed or failed.
     */
    public CompletableFuture<Void> saveCellEdits(List<Map<String, Object>> updates) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        if (dbManager == null || currentSheet == null || updates == null || updates.isEmpty()) {
            done.complete(null);
            return done;
        }

        updateSaveStatus("Saving", SAVE_BUSY);

        dbExecutor.submit(() -> {
            String tableName = DatabaseSetupService.sanitizeTableName(currentSheet);
            try (Connection conn = dbManager.getConnection()) {
                conn.setAutoCommit(false);
                int executed = executeUpdates(conn, tableName, updates);
                conn.commit();

                Platform.runLater(() -> {
                    for (Map<String, Object> update : updates) {
                        modifiedRowIds.remove((String) update.get("id"));
                    }
                    updateSaveStatus("Saved " + executed + " change" + (executed == 1 ? "" : "s"), SAVE_OK);
                    dataTable.refresh();
                });
                done.complete(null);

            } catch (SQLException | RuntimeException e) {
                Platform.runLater(() -> {
                    updateSaveStatus("Save failed", SAVE_ERROR);
                    Ui.showError(Ui.ownerOf(dataTable), "Database Sync Error",
                            "The change is shown in the table but was not saved to the database.\n"
                                    + "Close any program that has app_data/bistro_temp.db open, then make the change again.");
                });
                done.completeExceptionally(e);
            }
        });
        return done;
    }

    private int executeUpdates(Connection conn, String tableName, List<Map<String, Object>> updates) throws SQLException {
        Map<String, List<Map<String, Object>>> byColumn = new LinkedHashMap<>();
        for (Map<String, Object> update : updates) {
            byColumn.computeIfAbsent(DatabaseSetupService.sanitizeColumnName((String) update.get("col")),
                    k -> new ArrayList<>()).add(update);
        }

        int executed = 0;
        for (Map.Entry<String, List<Map<String, Object>>> entry : byColumn.entrySet()) {
            String sql = "UPDATE \"" + tableName + "\" SET \"" + entry.getKey() + "\" = ? WHERE _row_id = ?";
            try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
                int pending = 0;
                for (Map<String, Object> update : entry.getValue()) {
                    String value = (String) update.get("val");
                    pstmt.setString(1, value != null ? value : "");
                    pstmt.setInt(2, Integer.parseInt((String) update.get("id")));
                    pstmt.addBatch();
                    if (++pending >= 200) {
                        executed += sum(pstmt.executeBatch());
                        pending = 0;
                    }
                }
                if (pending > 0) {
                    executed += sum(pstmt.executeBatch());
                }
            }
        }
        return executed;
    }

    private static int sum(int[] counts) {
        int total = 0;
        for (int c : counts) {
            total += Math.max(c, 0);
        }
        return total;
    }

    private void updateSaveStatus(String text, String color) {
        if (saveStatusLabel != null) {
            saveStatusLabel.setText(text);
            saveStatusLabel.setStyle("-fx-text-fill: " + color + ";");
        }
    }

    // ================================================================
    // SHEET LOADING
    // ================================================================

    /** Shows a sheet of the imported workbook. */
    public void loadSheet(String sheetName) {
        if (multiSheetModel == null || sheetName == null) return;

        MultiSheetModel.SheetData sheetData = multiSheetModel.getSheet(sheetName);
        if (sheetData == null) return;

        if (sheetData.getRows().isEmpty()) {
            showEmptySheet(sheetName);
            return;
        }
        populateSheet(sheetName, new ArrayList<>(sheetData.getHeaders()), new ArrayList<>(sheetData.getRows()));
    }

    private void showEmptySheet(String sheetName) {
        currentSheet = sheetName;
        currentHeaders = List.of();
        lastLoadedHeaders = List.of();
        isUpdatingColumns = true;
        try {
            masterData = FXCollections.observableArrayList();
            filteredData = new FilteredList<>(masterData, p -> true);
            sortedData = new SortedList<>(filteredData);
            sortedData.comparatorProperty().bind(dataTable.comparatorProperty());
            dataTable.setItems(sortedData);
            dataTable.getColumns().clear();
            columnSelector.getItems().clear();
            filterRegistry.clear();
            uniquePredicates.clear();
        } finally {
            isUpdatingColumns = false;
        }
        dataTable.setPlaceholder(new Label("Sheet " + sheetName + " has no data rows."));
        sheetStatusLabel.setText("Sheet " + sheetName + " (no data rows)");
        updateMetadataLabels();
        dataVersion.set(dataVersion.get() + 1);
    }

    private void populateSheet(String sheetName, List<String> headers, List<Map<String, String>> rows) {
        currentSheet = sheetName;
        currentHeaders = List.copyOf(headers);
        boolean sameColumns = currentHeaders.equals(lastLoadedHeaders) && !currentHeaders.isEmpty();

        isUpdatingColumns = true;
        try {
            dataTable.getColumns().clear();
            masterData = FXCollections.observableArrayList(rows);

            if (!sameColumns) {
                // A different sheet: reset column choice and per-column filters
                columnSelector.getItems().setAll(currentHeaders);
                columnSelector.getCheckModel().checkAll();
                filterRegistry.clear();
                uniquePredicates.clear();
            }

            filteredData = new FilteredList<>(masterData, p -> true);
            sortedData = new SortedList<>(filteredData);
            sortedData.comparatorProperty().bind(dataTable.comparatorProperty());
            dataTable.setItems(sortedData);
        } finally {
            isUpdatingColumns = false;
        }

        updateTableColumns();
        applyGlobalFilters();
        updateMetadataLabels();
        updateSelectAllCheckBox();
        updateFilterBadges();

        if (sheetStatusLabel != null) sheetStatusLabel.setText("Sheet " + sheetName);
        dataTable.setPlaceholder(new Label("No records match the active filters."));
        dataTable.refresh();

        lastLoadedHeaders = currentHeaders;
        dataVersion.set(dataVersion.get() + 1);
    }

    private List<String> lastLoadedHeaders = List.of();

    private void handleSheetChange() {
        String selectedSheet = sheetSelector.getValue();
        if (selectedSheet != null && !selectedSheet.equals(currentSheet)) {
            loadSheet(selectedSheet);
        }
    }

    @FXML
    public void handleRefreshData() {
        refreshData();
    }

    /**
     * Reloads the current sheet. When the sheet exists in SQLite the rows come
     * from there on a background thread, so edits made by the AI assistant show
     * up. Otherwise the in-memory workbook is shown again.
     */
    public void refreshData() {
        if (currentSheet == null || busy.get()) return;

        if (dbManager != null) {
            loadSheetFromDatabase(currentSheet);
        } else if (multiSheetModel != null) {
            loadSheet(currentSheet);
        }
    }

    /** Forces the SQLite copy to be shown after a file has been ingested. */
    public void reloadFromDatabase() {
        if (currentSheet == null || dbManager == null || busy.get()) return;
        loadSheetFromDatabase(currentSheet);
    }

    private record SheetRows(List<String> headers, List<Map<String, String>> rows) {
    }

    private void loadSheetFromDatabase(String sheetName) {
        String table = DatabaseSetupService.sanitizeTableName(sheetName);
        busy.set(true);
        Task<SheetRows> task = new Task<>() {
            @Override
            protected SheetRows call() throws Exception {
                if (!dbManager.tableExists(table)) {
                    return null;
                }
                return readSheet(table);
            }
        };
        task.setOnSucceeded(e -> {
            busy.set(false);
            SheetRows sheet = task.getValue();
            if (sheet != null) {
                if (sheetName.equals(currentSheet)) {
                    // The database is the saved state, so no row is left marked as unsaved
                    modifiedRowIds.clear();
                    populateSheet(sheetName, sheet.headers(), sheet.rows());
                }
            } else if (multiSheetModel != null) {
                SheetRows fallback = modelSheet(sheetName);
                if (fallback != null && sheetName.equals(currentSheet)) {
                    populateSheet(sheetName, fallback.headers(), fallback.rows());
                }
            }
        });
        task.setOnFailed(e -> {
            busy.set(false);
            Ui.showError(Ui.ownerOf(dataTable), "Reload Failed",
                    "Could not read the sheet from the database. " + task.getException().getMessage());
        });
        Thread thread = new Thread(task, "sheet-db-read");
        thread.setDaemon(true);
        thread.start();
    }

    private SheetRows modelSheet(String sheetName) {
        MultiSheetModel.SheetData sheetData = multiSheetModel.getSheet(sheetName);
        if (sheetData == null || sheetData.getRows().isEmpty()) {
            return null;
        }
        return new SheetRows(new ArrayList<>(sheetData.getHeaders()), new ArrayList<>(sheetData.getRows()));
    }

    private SheetRows readSheet(String table) throws SQLException {
        try (Connection conn = dbManager.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT * FROM \"" + table + "\" ORDER BY _row_id")) {

            ResultSetMetaData meta = rs.getMetaData();
            int count = meta.getColumnCount();
            List<String> headers = new ArrayList<>();
            int idIndex = -1;
            for (int i = 1; i <= count; i++) {
                String name = meta.getColumnName(i);
                if (ROW_ID_KEY.equalsIgnoreCase(name)) {
                    idIndex = i;
                } else {
                    headers.add(name);
                }
            }

            List<Map<String, String>> rows = new ArrayList<>();
            while (rs.next()) {
                Map<String, String> row = new LinkedHashMap<>();
                for (int i = 1; i <= count; i++) {
                    String value = rs.getString(i);
                    row.put(meta.getColumnName(i), value != null ? value : "");
                }
                if (idIndex > 0) {
                    row.put(ROW_ID_KEY, String.valueOf(rs.getInt(idIndex)));
                }
                rows.add(row);
            }
            return new SheetRows(headers, rows);
        }
    }

    // ================================================================
    // TABLE COLUMNS
    // ================================================================

    private void updateTableColumns() {
        dataTable.getColumns().clear();
        List<String> selectedColumns = columnSelector.getCheckModel().getCheckedItems();

        for (String colName : selectedColumns) {
            if (ROW_ID_KEY.equals(colName)) continue;

            TableColumn<Map<String, String>, String> column = new TableColumn<>(colName);
            // The header text stays visible so sorting, editing and auto-size work.
            // The data key lives in userData.
            column.setUserData(colName);
            column.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().getOrDefault(colName, "")));
            column.setCellFactory(createEditableCellFactory());
            setupColumnMenu(column, colName);
            dataTable.getColumns().add(column);
        }

        autoSizeColumns();
        updateSelectAllCheckBox();
    }

    // ================================================================
    // EXCEL-STYLE FILTERS & SORTING
    // ================================================================

    private void setupColumnMenu(TableColumn<Map<String, String>, String> column, String colName) {
        Label badge = new Label("\u25BD");
        badge.getStyleClass().add("filtered-header");
        badge.setMaxHeight(Double.MAX_VALUE);
        badge.setVisible(false);
        column.setGraphic(badge);
        column.setContextMenu(createColumnMenu(column, colName));
        // Left click on the badge opens the same menu a right click shows
        badge.setOnMouseClicked(e -> {
            column.getContextMenu().show(badge, e.getScreenX(), e.getScreenY());
            e.consume();
        });
    }

    private ContextMenu createColumnMenu(TableColumn<Map<String, String>, String> column, String colName) {
        MenuItem sortAsc = new MenuItem("Sort A to Z");
        sortAsc.setOnAction(e -> setSort(column, TableColumn.SortType.ASCENDING));

        MenuItem sortDesc = new MenuItem("Sort Z to A");
        sortDesc.setOnAction(e -> setSort(column, TableColumn.SortType.DESCENDING));

        MenuItem clearSort = new MenuItem("Clear Sort");
        clearSort.setOnAction(e -> dataTable.getSortOrder().remove(column));

        MenuItem clearFilter = new MenuItem("Clear Filter from " + colName);
        clearFilter.setOnAction(e -> {
            filterRegistry.clearColumn(colName);
            uniquePredicates.remove(colName);
            applyCombinedFilters();
            updateFilterBadges();
        });

        CustomMenuItem uniqueValuesItem = createUniqueValueChecklist(colName);
        Menu advancedFilters = createAdvancedFiltersMenu(colName);

        return new ContextMenu(
                sortAsc, sortDesc, clearSort,
                new SeparatorMenuItem(),
                clearFilter,
                new SeparatorMenuItem(),
                uniqueValuesItem,
                new SeparatorMenuItem(),
                advancedFilters
        );
    }

    private void setSort(TableColumn<Map<String, String>, String> column, TableColumn.SortType type) {
        column.setSortType(type);
        if (!dataTable.getSortOrder().contains(column)) {
            dataTable.getSortOrder().add(column);
        }
    }

    /** Shows the filter badge on every column that has a filter. No columns are rebuilt. */
    private void updateFilterBadges() {
        for (TableColumn<Map<String, String>, ?> column : dataTable.getColumns()) {
            String key = keyOf(column);
            boolean filtered = filterRegistry.hasFilter(key);
            if (column.getGraphic() instanceof Label badge) {
                badge.setVisible(filtered);
                badge.setTooltip(filtered ? new Tooltip("Filter active. Click to change.") : null);
            }
        }
    }

    // ================================================================
    // STATUS
    // ================================================================

    private void showStatusMessage(String message) {
        if (statusLabel == null) return;
        statusReset.stop();
        statusLabel.setText(message);
        statusReset.playFromStart();
    }

    private void setStatusText(String text) {
        if (statusLabel == null) return;
        statusLabel.setText(text);
    }

    // ================================================================
    // HELPERS
    // ================================================================

    private void autoSizeColumns() {
        Platform.runLater(() -> {
            final double MIN_COLUMN_WIDTH = 80.0;
            final double MAX_COLUMN_WIDTH = 300.0;
            javafx.scene.text.Font font = javafx.scene.text.Font.font("System", 13);

            for (TableColumn<Map<String, String>, ?> column : dataTable.getColumns()) {
                double maxContentWidth = 0;

                String headerText = column.getText();
                if (headerText != null) {
                    javafx.scene.text.Text text = new javafx.scene.text.Text(headerText);
                    text.setFont(font);
                    maxContentWidth = Math.max(maxContentWidth, text.getLayoutBounds().getWidth() + 20.0);
                }

                int rowCount = 0;
                for (Map<String, String> row : dataTable.getItems()) {
                    if (rowCount++ > 100) break;
                    Object cellValue = column.getCellData(row);
                    if (cellValue != null && !cellValue.toString().isEmpty()) {
                        javafx.scene.text.Text text = new javafx.scene.text.Text(cellValue.toString());
                        text.setFont(font);
                        maxContentWidth = Math.max(maxContentWidth, text.getLayoutBounds().getWidth() + 25.0);
                    }
                }

                if (maxContentWidth == 0) {
                    maxContentWidth = 120.0;
                }

                double calculatedWidth = Math.min(
                        Math.max(MIN_COLUMN_WIDTH, maxContentWidth + 20.0),
                        MAX_COLUMN_WIDTH
                );

                column.setMinWidth(MIN_COLUMN_WIDTH);
                column.setPrefWidth(calculatedWidth);
                column.setMaxWidth(MAX_COLUMN_WIDTH);
            }
        });
    }

    private CustomMenuItem createUniqueValueChecklist(String colName) {
        List<String> uniqueValues = new ArrayList<>(new TreeSet<>(masterData.stream()
                .map(row -> row.getOrDefault(colName, ""))
                .toList()));

        // One predicate per column, reused while the menu is rebuilt, so that
        // "Clear Filter" and the badge always refer to the same registry key.
        Set<String> checked = new HashSet<>();
        Predicate<Map<String, String>> predicate = uniquePredicates.get(colName);
        if (predicate == null) {
            checked.addAll(uniqueValues);
            predicate = row -> checked.contains(row.getOrDefault(colName, ""));
            uniquePredicates.put(colName, predicate);
            filterRegistry.addPredicate(colName, predicate);
        } else {
            for (String value : uniqueValues) {
                if (predicate.test(Map.of(colName, value))) {
                    checked.add(value);
                }
            }
        }

        CheckListView<String> checkListView = new CheckListView<>(FXCollections.observableArrayList(uniqueValues));
        checkListView.setPrefHeight(200);
        if (checked.size() == uniqueValues.size()) {
            checkListView.getCheckModel().checkAll();
        } else {
            for (String value : checked) {
                checkListView.getCheckModel().check(value);
            }
        }

        CheckBox selectAll = new CheckBox("Select All");
        selectAll.setSelected(checked.size() == uniqueValues.size());
        selectAll.setOnAction(e -> {
            if (selectAll.isSelected()) {
                checkListView.getCheckModel().checkAll();
            } else {
                checkListView.getCheckModel().clearChecks();
            }
        });

        checkListView.getCheckModel().getCheckedItems().addListener((ListChangeListener<String>) c -> {
            List<String> nowChecked = checkListView.getCheckModel().getCheckedItems();
            selectAll.setSelected(nowChecked.size() == uniqueValues.size());

            checked.clear();
            checked.addAll(nowChecked);
            applyCombinedFilters();
            updateFilterBadges();
        });

        VBox vbox = new VBox(5, selectAll, checkListView);
        vbox.setPadding(new Insets(5));

        CustomMenuItem customMenuItem = new CustomMenuItem(vbox);
        customMenuItem.setHideOnClick(false);
        return customMenuItem;
    }

    private Menu createAdvancedFiltersMenu(String colName) {
        Menu menu = new Menu("Filters");

        boolean isNumeric = masterData.stream()
                .map(row -> row.getOrDefault(colName, ""))
                .filter(s -> !s.isEmpty())
                .limit(10)
                .allMatch(s -> s.matches("-?\\d+(\\.\\d+)?"));

        if (isNumeric) {
            menu.getItems().addAll(
                    createFilterDialogItem(colName, "Greater Than",
                            val -> row -> tryParseDouble(row.get(colName)) > tryParseDouble(val)),
                    createFilterDialogItem(colName, "Less Than",
                            val -> row -> tryParseDouble(row.get(colName)) < tryParseDouble(val)),
                    createBetweenFilterItem(colName)
            );
        } else {
            menu.getItems().addAll(
                    createFilterDialogItem(colName, "Equals",
                            val -> row -> row.getOrDefault(colName, "").equalsIgnoreCase(val)),
                    createFilterDialogItem(colName, "Contains",
                            val -> row -> row.getOrDefault(colName, "").toLowerCase().contains(val.toLowerCase())),
                    createFilterDialogItem(colName, "Begins With",
                            val -> row -> row.getOrDefault(colName, "").toLowerCase().startsWith(val.toLowerCase())),
                    createFilterDialogItem(colName, "Ends With",
                            val -> row -> row.getOrDefault(colName, "").toLowerCase().endsWith(val.toLowerCase()))
            );
        }

        return menu;
    }

    private MenuItem createFilterDialogItem(String colName, String label,
                                            java.util.function.Function<String, Predicate<Map<String, String>>> predicateFactory) {
        MenuItem item = new MenuItem(label);
        item.setOnAction(e -> {
            Optional<String> result = Ui.askText(Ui.ownerOf(dataTable), label,
                    "Enter criteria for " + colName, "");
            if (result.isPresent() && !result.get().trim().isEmpty()) {
                filterRegistry.addPredicate(colName, predicateFactory.apply(result.get().trim()));
                applyCombinedFilters();
                updateFilterBadges();
            }
        });
        return item;
    }

    private MenuItem createBetweenFilterItem(String colName) {
        MenuItem item = new MenuItem("Between");
        item.setOnAction(e -> {
            Optional<String> min = Ui.askText(Ui.ownerOf(dataTable), "Between", "Enter the minimum for " + colName, "");
            if (min.isEmpty()) return;
            Optional<String> max = Ui.askText(Ui.ownerOf(dataTable), "Between", "Enter the maximum for " + colName, "");
            if (max.isEmpty()) return;
            filterRegistry.addPredicate(colName, row -> {
                double val = tryParseDouble(row.get(colName));
                return val >= tryParseDouble(min.get()) && val <= tryParseDouble(max.get());
            });
            applyCombinedFilters();
            updateFilterBadges();
        });
        return item;
    }

    private double tryParseDouble(String val) {
        try {
            return Double.parseDouble(val);
        } catch (Exception e) {
            return 0;
        }
    }

    private void applyGlobalFilters() {
        if (filteredData == null) return;

        LocalDate start = startDatePicker.getValue();
        LocalDate end = endDatePicker.getValue();
        String searchText = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase();

        List<Predicate<Map<String, String>>> globals = new ArrayList<>();
        String note = "";

        if (start != null && end != null && start.isAfter(end)) {
            note = "Start date is after end date. Date filter ignored.";
        } else if (start != null || end != null) {
            // Every column is checked for a parsable date. Rows with no date are kept.
            globals.add(row -> !hasDate(row) || checkDateRange(row, start, end));
            note = "Date filter reads any column formatted as a date.";
        }

        if (!searchText.isEmpty()) {
            globals.add(row -> row.entrySet().stream()
                    .filter(entry -> !ROW_ID_KEY.equals(entry.getKey()))
                    .anyMatch(entry -> entry.getValue() != null && entry.getValue().toLowerCase().contains(searchText)));
        }

        filterRegistry.setPredicates("__global__", globals);
        applyCombinedFilters();
        statusBaseline = note;
        setStatusText(note);
    }

    private void applyCombinedFilters() {
        if (filteredData != null) {
            filteredData.setPredicate(filterRegistry.getCombinedPredicate());
            updateMetadataLabels();
        }
    }

    private boolean hasDate(Map<String, String> row) {
        for (Map.Entry<String, String> entry : row.entrySet()) {
            if (ROW_ID_KEY.equals(entry.getKey())) continue;
            if (entry.getValue() != null && parseDate(entry.getValue()) != null) {
                return true;
            }
        }
        return false;
    }

    private boolean checkDateRange(Map<String, String> row, LocalDate start, LocalDate end) {
        for (Map.Entry<String, String> entry : row.entrySet()) {
            if (ROW_ID_KEY.equals(entry.getKey()) || entry.getValue() == null) continue;
            LocalDate date = parseDate(entry.getValue());
            if (date != null) {
                if (start != null && date.isBefore(start)) return false;
                if (end != null && date.isAfter(end)) return false;
                return true;
            }
        }
        return false;
    }

    private LocalDate parseDate(String val) {
        List<DateTimeFormatter> formatters = List.of(
                DateTimeFormatter.ISO_LOCAL_DATE,
                DateTimeFormatter.ofPattern("d/M/yyyy"),
                DateTimeFormatter.ofPattern("dd/MM/yyyy"),
                DateTimeFormatter.ofPattern("yyyy-MM-dd")
        );

        for (DateTimeFormatter fmt : formatters) {
            try {
                return LocalDate.parse(val, fmt);
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }

    private void updateMetadataLabels() {
        int rows = (filteredData != null) ? filteredData.size() : 0;
        int total = masterData.size();
        int cols = dataTable.getColumns().size();

        rowCountLabel.setText(rows + (rows == 1 ? " row" : " rows"));
        colCountLabel.setText(cols + (cols == 1 ? " column" : " columns"));

        if (sheetStatusLabel != null && currentSheet != null) {
            sheetStatusLabel.setText("Sheet " + currentSheet);
        }
        if (rowStatusLabel != null) {
            rowStatusLabel.setText(rows == total
                    ? total + (total == 1 ? " row" : " rows")
                    : "Showing " + rows + " of " + total + " rows");
        }
        if (colStatusLabel != null) {
            colStatusLabel.setText(cols + " of " + columnSelector.getItems().size() + " columns shown");
        }

        footerRowCount.set(rows + (rows == 1 ? " row" : " rows"));
        footerColumnCount.set(cols + (cols == 1 ? " column" : " columns"));
    }

}
