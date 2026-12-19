package com.example.app.controller;

import com.example.app.db.DatabaseSetupService;
import com.example.app.service.aiUsages.QwenAgentService;
import com.example.app.util.Ui;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AI Review tab. Questions go to the local model, which writes SQL that runs
 * against the SQLite copy of the workbook. Cleaning works on rows that carry a
 * _row_id and writes every change back to SQLite through DataController.
 */
public class AiChatController {

    private static final Logger logger = LoggerFactory.getLogger(AiChatController.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final int MAX_LISTED_CHANGES = 20;
    private static final int MAX_TABLE_ROWS_SHOWN = 10;
    private static final List<String> STARTER_PROMPTS = List.of(
            "How many rows are in this sheet?",
            "Count the applications by country",
            "Show the first 10 rows");

    @FXML private VBox aiChatViewRoot;
    @FXML private Label modelStatusLabel;
    @FXML private ScrollPane chatScrollPane;
    @FXML private VBox chatContainer;
    @FXML private TextField chatInput;
    @FXML private Button sendChatBtn;
    @FXML private Button clearChatBtn;
    @FXML private ComboBox<String> columnSelector;
    @FXML private ComboBox<Integer> batchSizeSelector;
    @FXML private Label columnTypeLabel;
    @FXML private Button cleanColumnBtn;
    @FXML private Button cleanDataBtn;
    @FXML private Button terminateBtn;
    @FXML private ProgressBar aiProgressBar;
    @FXML private Label aiStatusLabel;

    private final QwenAgentService qwenService = QwenAgentService.getInstance();
    private DataController dataController;

    /** True while a question or a cleaning run is in progress. */
    private final BooleanProperty busy = new SimpleBooleanProperty(false);
    /** True while a cleaning run that can be stopped is in progress. */
    private final BooleanProperty cleaning = new SimpleBooleanProperty(false);
    private final BooleanProperty stopping = new SimpleBooleanProperty(false);
    private final BooleanProperty modelReady = new SimpleBooleanProperty(false);
    private final BooleanProperty hasData = new SimpleBooleanProperty(false);

    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private Timeline modelPoll;
    private boolean startersShown;

    // ===== INITIALIZATION =====

    @FXML
    public void initialize() {
        batchSizeSelector.getItems().setAll(5, 10, 20, 50);
        batchSizeSelector.getSelectionModel().select(Integer.valueOf(20));

        BooleanBinding notReady = Bindings.or(Bindings.not(modelReady), Bindings.not(hasData));
        BooleanBinding cannotClean = Bindings.or(notReady, busy);
        cleanColumnBtn.disableProperty().bind(cannotClean);
        cleanDataBtn.disableProperty().bind(cannotClean);
        sendChatBtn.disableProperty().bind(Bindings.or(notReady, busy));
        chatInput.disableProperty().bind(busy);
        columnSelector.disableProperty().bind(busy);
        batchSizeSelector.disableProperty().bind(busy);
        clearChatBtn.disableProperty().bind(busy);

        terminateBtn.visibleProperty().bind(cleaning);
        terminateBtn.managedProperty().bind(cleaning);
        terminateBtn.disableProperty().bind(stopping);
        aiProgressBar.visibleProperty().bind(busy);
        aiProgressBar.managedProperty().bind(busy);

        cleanColumnBtn.setTooltip(new Tooltip("Rewrites every value of the column to one consistent form."));
        cleanDataBtn.setTooltip(new Tooltip(
                "Asks the model about each visible row, one at a time. Slow on large sheets."));

        columnSelector.valueProperty().addListener((obs, oldVal, newVal) -> {
            if (newVal != null) detectColumnType(newVal);
        });

        columnTypeLabel.setText("");
        watchModelLoad();
        updateModelStatus();
        updateDataStatus();
    }

    public void setDataController(DataController dataController) {
        this.dataController = dataController;
        updateDataStatus();
    }

    /**
     * Polls the model loader on the FX thread until the model is ready or two
     * minutes pass. The timeline stops itself, so no thread is left behind.
     */
    private void watchModelLoad() {
        if (modelPoll != null) modelPoll.stop();
        modelPoll = new Timeline(new KeyFrame(Duration.millis(500), e -> {
            if (qwenService.isAvailable() || aiChatViewRoot.getScene() == null) {
                modelPoll.stop();
            }
            updateModelStatus();
        }));
        modelPoll.setCycleCount(240);
        modelPoll.play();
    }

    private void updateModelStatus() {
        boolean ready = qwenService.isAvailable();
        modelReady.set(ready);
        if (ready) {
            modelStatusLabel.setText("Model ready");
            modelStatusLabel.getStyleClass().setAll("status", "status-ok");
        } else if (modelPoll != null && modelPoll.getStatus() == Timeline.Status.RUNNING) {
            modelStatusLabel.setText("Model loading");
            modelStatusLabel.getStyleClass().setAll("status", "status-warn");
        } else {
            modelStatusLabel.setText("Model unavailable");
            modelStatusLabel.getStyleClass().setAll("status", "status-error");
        }
        updateDataStatus();
    }

    /** Data is usable when a file has been ingested and the table shows one of its sheets. */
    private void updateDataStatus() {
        boolean sheetShown = dataController != null && dataController.getCurrentSheet() != null;
        hasData.set(qwenService.hasCachedData() && sheetShown);
        if (busy.get()) return;
        if (!modelReady.get()) {
            aiStatusLabel.setText(modelPoll != null && modelPoll.getStatus() == Timeline.Status.RUNNING
                    ? "The local model is loading."
                    : "The local model file is missing. Run the launcher again to download it.");
        } else if (!hasData.get()) {
            aiStatusLabel.setText("Open a workbook to start.");
        } else {
            aiStatusLabel.setText("Ready.");
            if (chatContainer.getChildren().isEmpty()) {
                addStarterPrompts();
            }
        }
    }

    /** Refreshes the column picker after the table shows a new or reloaded sheet. */
    public void onTableDataChanged() {
        Platform.runLater(() -> {
            populateColumns();
            updateDataStatus();
        });
    }

    /** Called after a file was opened. The SQLite import reports its own status. */
    public void notifyFileLoaded(String fileName) {
        Platform.runLater(() -> {
            updateModelStatus();
            populateColumns();
        });
    }

    /** Kept for the screenshot harness, which feeds rows directly. */
    public void notifyFileLoaded(String fileName, List<Map<String, String>> dataRows) {
        if (dataRows != null && !dataRows.isEmpty()) {
            qwenService.ingestDatasetSnapshot(fileName, dataRows);
        }
        notifyFileLoaded(fileName);
    }

    public void updateDatabaseStatus(String fileName, Map<String, Integer> sheetRowCounts) {
        Platform.runLater(() -> {
            int sheets = sheetRowCounts != null ? sheetRowCounts.size() : 0;
            int rows = sheetRowCounts != null ? sheetRowCounts.values().stream().mapToInt(Integer::intValue).sum() : 0;
            chatContainer.getChildren().clear();
            startersShown = false;
            addAssistantMessage("Loaded " + fileName + " into the database with " + sheets
                    + (sheets == 1 ? " sheet" : " sheets") + " and " + rows + " rows. "
                    + "Ask a question or pick a column to clean.");
            addStarterPrompts();
            updateModelStatus();
            populateColumns();
        });
    }

    private void populateColumns() {
        List<String> headers = dataController == null
                ? List.of() : dataController.getCurrentHeaders();
        String previous = columnSelector.getValue();
        columnSelector.getItems().setAll(headers);
        columnTypeLabel.setText("");
        if (headers.isEmpty()) {
            columnSelector.getSelectionModel().clearSelection();
        } else if (previous != null && headers.contains(previous)) {
            columnSelector.getSelectionModel().select(previous);
        } else {
            columnSelector.getSelectionModel().select(0);
        }
        updateDataStatus();
    }

    private void detectColumnType(String columnName) {
        List<String> samples = new ArrayList<>();
        if (dataController != null && dataController.getFilteredData() != null) {
            for (Map<String, String> row : dataController.getFilteredData()) {
                String value = row.get(columnName);
                if (value != null && !value.isEmpty()) {
                    samples.add(value);
                }
                if (samples.size() >= 10) break;
            }
        }
        if (samples.isEmpty()) {
            columnTypeLabel.setText("");
            return;
        }
        QwenAgentService.ColumnType type = qwenService.detectColumnType(columnName, samples);
        columnTypeLabel.setText("Detected as " + type.name().toLowerCase(Locale.ROOT));
    }

    // ===== BUSY STATE =====

    private void begin(boolean stoppable, String status) {
        stopRequested.set(false);
        stopping.set(false);
        busy.set(true);
        cleaning.set(stoppable);
        aiProgressBar.setProgress(stoppable ? 0 : ProgressBar.INDETERMINATE_PROGRESS);
        aiStatusLabel.setText(status);
        aiStatusLabel.getStyleClass().setAll("status", "status-info");
    }

    private void end() {
        busy.set(false);
        cleaning.set(false);
        stopping.set(false);
        updateDataStatus();
    }

    private void setStatus(String text, String styleClass) {
        aiStatusLabel.setText(text);
        aiStatusLabel.getStyleClass().setAll("status", styleClass);
    }

    // ===== CHAT =====

    @FXML
    private void handleSendMessage() {
        if (chatInput.isDisabled()) return;
        String text = chatInput.getText() == null ? "" : chatInput.getText().trim();
        if (text.isEmpty()) return;
        sendQuestion(text);
    }

    private void sendQuestion(String text) {
        addUserMessage(text);
        chatInput.clear();
        begin(false, "Thinking.");

        qwenService.chat(text, null)
                .whenCompleteAsync((result, error) -> {
                    if (error != null) {
                        Throwable cause = error.getCause() != null ? error.getCause() : error;
                        logger.error("Chat failed", cause);
                        addSystemMessage("The question could not be answered. " + message(cause), "chat-system-error");
                    } else {
                        addAssistantMessage(formatAnswer(result));
                    }
                    end();
                }, Platform::runLater);
    }

    private static String formatAnswer(QwenAgentService.QueryResult result) {
        StringBuilder sb = new StringBuilder(result.getNaturalLanguageResponse() == null
                ? "" : result.getNaturalLanguageResponse().trim());
        if (result.getSqlExecuted() != null && !result.getSqlExecuted().isBlank()) {
            sb.append("\n\nSQL\n").append(result.getSqlExecuted().trim());
        }
        if (result.hasData()) {
            sb.append("\n\nRows\n");
            int shown = 0;
            for (Map<String, Object> row : result.getRows()) {
                if (shown++ >= MAX_TABLE_ROWS_SHOWN) {
                    sb.append("- ").append(result.getRows().size() - MAX_TABLE_ROWS_SHOWN).append(" more rows\n");
                    break;
                }
                StringBuilder line = new StringBuilder("- ");
                int i = 0;
                for (Object value : row.values()) {
                    if (i++ > 0) line.append(", ");
                    line.append(value == null ? "null" : value.toString());
                }
                sb.append(line).append('\n');
            }
        }
        return sb.toString().trim();
    }

    @FXML
    private void handleClearChat() {
        if (!Ui.confirm(Ui.ownerOf(aiChatViewRoot), "Clear Chat", "Remove every message from the chat?",
                "Clear", "Cancel")) {
            return;
        }
        chatContainer.getChildren().clear();
        startersShown = false;
        addSystemMessage(qwenService.hasCachedData()
                ? "Chat cleared. The data is still loaded."
                : "Chat cleared. Open a workbook to start.", "chat-system-info");
        if (modelReady.get() && hasData.get()) {
            addStarterPrompts();
        }
    }

    // ===== CLEAN COLUMN =====

    @FXML
    private void handleCleanColumn() {
        String selectedColumn = columnSelector.getValue();
        if (selectedColumn == null || busy.get()) return;
        String sheet = dataController == null ? null : dataController.getCurrentSheet();
        if (sheet == null) {
            addSystemMessage("Open a workbook first.", "chat-system-error");
            return;
        }

        int batchSize = batchSizeSelector.getValue() != null ? batchSizeSelector.getValue() : 20;
        addSystemMessage("Cleaning column " + selectedColumn + " in batches of " + batchSize + ".",
                "chat-system-info");
        begin(true, "Reading " + selectedColumn);

        qwenService.resetStopFlag();
        qwenService.cleanColumn(DatabaseSetupService.sanitizeTableName(sheet), selectedColumn, batchSize,
                        (progress, message) -> Platform.runLater(() -> {
                            if (!stopping.get()) {
                                aiProgressBar.setProgress(progress);
                                aiStatusLabel.setText(message);
                            }
                        }))
                .whenCompleteAsync((result, error) -> {
                    if (error != null) {
                        Throwable cause = error.getCause() != null ? error.getCause() : error;
                        if (stopRequested.get()) {
                            addSystemMessage("Stopped. Changes made before the stop are kept.", "chat-system-warn");
                        } else {
                            logger.error("Column cleaning failed", cause);
                            addSystemMessage("Column cleaning failed. " + message(cause), "chat-system-error");
                        }
                    } else if (result.hasChanges()) {
                        addResultMessage("Cleaned " + result.getColumnName() + ", " + result.getRowsChanged()
                                + (result.getRowsChanged() == 1 ? " row changed." : " rows changed."));
                        addChangeDetails(result.getChanges());
                        reloadTable();
                    } else {
                        addResultMessage("Column " + result.getColumnName() + " is already clean.");
                    }
                    end();
                }, Platform::runLater);
    }

    // ===== CLEAN ALL ROWS =====

    /**
     * Asks the model for corrections for every visible row that carries a row
     * id. Changes are keyed by _row_id and written to SQLite by DataController.
     */
    @FXML
    private void handleCleanData() {
        if (dataController == null || busy.get()) return;

        List<Map<String, String>> rows = new ArrayList<>();
        int withoutId = 0;
        if (dataController.getFilteredData() != null) {
            for (Map<String, String> row : dataController.getFilteredData()) {
                if (row.get(DataController.ROW_ID_KEY) != null) {
                    rows.add(new LinkedHashMap<>(row));
                } else {
                    withoutId++;
                }
            }
        }
        if (rows.isEmpty()) {
            addSystemMessage("No rows with a database id. Wait for the import to finish, then try again.",
                    "chat-system-warn");
            return;
        }
        if (withoutId > 0) {
            addSystemMessage(withoutId + " rows have no database id yet and are skipped.", "chat-system-warn");
        }

        addSystemMessage("Checking " + rows.size() + " rows, one at a time.", "chat-system-info");
        begin(true, "Checking " + rows.size() + " rows.");

        Task<CleanRun> task = new Task<>() {
            @Override
            protected CleanRun call() {
                List<Map<String, Object>> batch = new ArrayList<>();
                int done = 0;
                for (Map<String, String> row : rows) {
                    if (stopRequested.get() || Thread.currentThread().isInterrupted()) {
                        break;
                    }
                    Map<String, String> sample = new LinkedHashMap<>(row);
                    sample.remove(DataController.ROW_ID_KEY);
                    try {
                        Map<String, String> corrections = qwenService.suggestCorrections(sample).get();
                        if (corrections != null) {
                            for (Map.Entry<String, String> entry : corrections.entrySet()) {
                                if (entry.getValue() == null || Objects.equals(entry.getValue(), row.get(entry.getKey()))) {
                                    continue;
                                }
                                batch.add(Map.of("id", row.get(DataController.ROW_ID_KEY),
                                        "col", entry.getKey(), "val", entry.getValue()));
                            }
                        }
                    } catch (CancellationException e) {
                        break;
                    } catch (Exception e) {
                        logger.warn("No correction for a row, reason {}", e.getMessage());
                    }
                    done++;
                    if (done % 10 == 0) {
                        final int progress = done;
                        final int changes = batch.size();
                        Platform.runLater(() -> {
                            if (!stopping.get()) {
                                aiProgressBar.setProgress((double) progress / rows.size());
                                aiStatusLabel.setText("Checked " + progress + " of " + rows.size()
                                        + " rows, " + changes + " changes so far.");
                            }
                        });
                    }
                }
                return new CleanRun(done, batch, stopRequested.get());
            }
        };
        task.setOnSucceeded(e -> saveRun(task.getValue(), rows.size()));
        task.setOnFailed(e -> {
            logger.error("Row cleaning failed", task.getException());
            addSystemMessage("Row cleaning failed. " + message(task.getException()), "chat-system-error");
            end();
        });
        Thread thread = new Thread(task, "ai-clean-rows");
        thread.setDaemon(true);
        thread.start();
    }

    private record CleanRun(int rowsChecked, List<Map<String, Object>> batch, boolean stopped) {
    }

    /** Writes the collected edits to SQLite, then reloads the table from the database. */
    private void saveRun(CleanRun run, int totalRows) {
        setStatus("Saving " + run.batch().size() + " changes.", "status-info");
        dataController.saveCellEdits(run.batch()).whenComplete((unused, error) -> Platform.runLater(() -> {
            if (error != null) {
                addSystemMessage("The changes were not saved. " + message(error), "chat-system-error");
            } else if (!run.batch().isEmpty()) {
                addResultMessage("Checked " + run.rowsChecked() + " of " + totalRows + " rows, "
                        + run.batch().size() + " changes saved.");
                reloadTable();
            } else if (run.stopped()) {
                addResultMessage("Stopped after " + run.rowsChecked() + " rows. Nothing needed a change.");
            } else {
                addResultMessage("Checked " + run.rowsChecked() + " rows. Nothing needed a change.");
            }
            if (run.stopped() && !run.batch().isEmpty()) {
                addSystemMessage("Stopped by you. Changes made before the stop are saved.", "chat-system-warn");
            }
            end();
        }));
    }

    private void reloadTable() {
        if (dataController != null) {
            dataController.reloadFromDatabase();
        }
    }

    @FXML
    private void handleTerminate() {
        if (!cleaning.get() || stopping.get()) return;
        if (!Ui.confirm(Ui.ownerOf(aiChatViewRoot), "Stop Cleaning",
                "Stop the cleaning run? Changes made so far are kept.", "Stop", "Keep Running")) {
            return;
        }
        stopRequested.set(true);
        stopping.set(true);
        qwenService.requestStop();
        aiStatusLabel.setText("Stopping after the current row.");
    }

    // ===== MESSAGES =====

    /** A bubble whose width follows the chat pane instead of a snapshot of it. */
    private VBox bubble(String styleClasses, double widthFraction) {
        VBox box = new VBox(4);
        box.getStyleClass().setAll(styleClasses.split(" "));
        box.maxWidthProperty().bind(chatContainer.widthProperty().multiply(widthFraction));
        return box;
    }

    private void wrapAndAdd(Region bubble, Pos alignment) {
        HBox wrapper = new HBox();
        wrapper.setAlignment(alignment);
        wrapper.setPadding(new Insets(5, 10, 5, 10));
        wrapper.getChildren().add(bubble);
        chatContainer.getChildren().add(wrapper);
        scrollToBottom();
    }

    private void addAssistantMessage(String content) {
        addBubble(content, "chat-message", 0.85, Pos.CENTER_LEFT, true, "chat-meta");
    }

    private void addUserMessage(String content) {
        addBubble(content, "chat-message-user", 0.7, Pos.CENTER_RIGHT, false, "chat-meta-user");
    }

    private void addResultMessage(String content) {
        addBubble(content, "chat-message chat-result", 0.85, Pos.CENTER_LEFT, false, "chat-meta");
    }

    private void addBubble(String content, String styleClasses, double widthFraction, Pos alignment,
                           boolean copyable, String metaClass) {
        VBox box = bubble(styleClasses, widthFraction);

        Label label = new Label(content == null ? "" : content);
        label.setWrapText(true);
        label.setMaxWidth(Double.MAX_VALUE);
        box.getChildren().add(label);

        HBox footer = new HBox(6);
        footer.setAlignment(Pos.CENTER_LEFT);
        Label timeLabel = new Label(time(styleClasses.contains("chat-message-user") ? "You" : "Qwen"));
        timeLabel.getStyleClass().add(metaClass);
        footer.getChildren().add(timeLabel);
        if (copyable && content != null && !content.isEmpty()) {
            Button copy = new Button("Copy");
            copy.getStyleClass().add("chat-copy");
            copy.setOnAction(e -> {
                ClipboardContent clipboardContent = new ClipboardContent();
                clipboardContent.putString(content);
                Clipboard.getSystemClipboard().setContent(clipboardContent);
                setStatus("Message copied.", "status-ok");
            });
            footer.getChildren().add(copy);
        }
        box.getChildren().add(footer);

        if (startersShown) {
            chatContainer.getChildren().removeIf(node -> node.getStyleClass().contains("chat-starters"));
            startersShown = false;
        }
        wrapAndAdd(box, alignment);
    }

    private void addSystemMessage(String content, String styleClass) {
        HBox wrapper = new HBox();
        wrapper.setAlignment(Pos.CENTER);
        wrapper.setPadding(new Insets(5, 0, 5, 0));
        Label label = new Label(content);
        label.setWrapText(true);
        label.getStyleClass().addAll("chat-system", styleClass);
        wrapper.getChildren().add(label);
        chatContainer.getChildren().add(wrapper);
        scrollToBottom();
    }

    private void addChangeDetails(List<QwenAgentService.RowChange> changes) {
        if (changes == null || changes.isEmpty()) return;

        StringBuilder details = new StringBuilder("Changes made");
        int listed = 0;
        for (QwenAgentService.RowChange change : changes) {
            if (listed++ >= MAX_LISTED_CHANGES) {
                details.append("\n- and ").append(changes.size() - MAX_LISTED_CHANGES).append(" more");
                break;
            }
            details.append("\n- Row ").append(change.getRowId()).append(", ")
                    .append(quote(change.getOriginalValue())).append(" changed to ")
                    .append(quote(change.getCleanedValue()));
        }
        addBubble(details.toString(), "chat-message chat-changes", 0.85, Pos.CENTER_LEFT, true, "chat-meta");
    }

    private static String quote(String value) {
        if (value == null) return "an empty value";
        String trimmed = value.length() > 30 ? value.substring(0, 30) + "..." : value;
        return "\"" + trimmed + "\"";
    }

    private void addStarterPrompts() {
        if (startersShown) return;
        startersShown = true;
        FlowPane pane = new FlowPane();
        pane.getStyleClass().add("chat-starters");
        pane.setHgap(8);
        pane.setVgap(8);
        pane.setPadding(new Insets(5, 10, 5, 10));
        for (String prompt : STARTER_PROMPTS) {
            Button button = new Button(prompt);
            button.getStyleClass().add("starter-prompt");
            button.setOnAction(e -> sendQuestion(prompt));
            pane.getChildren().add(button);
        }
        chatContainer.getChildren().add(pane);
        scrollToBottom();
    }

    private void scrollToBottom() {
        Platform.runLater(() -> chatScrollPane.setVvalue(1.0));
    }

    private static String time(String sender) {
        return sender + " " + LocalDateTime.now().format(TIME);
    }

    private static String message(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() != null ? root.getMessage() : root.toString();
    }
}
