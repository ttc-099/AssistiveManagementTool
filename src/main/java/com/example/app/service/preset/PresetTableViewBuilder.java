package com.example.app.service.preset;

import com.example.app.service.preset.PresetDataModels.LocalVsInternationalRow;
import com.example.app.service.preset.PresetDataModels.ProgrammeInterestRow;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.value.ObservableValue;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.util.Callback;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Builds the preset tables. Fonts, colours and alignment come from the shared
 * stylesheet, so a selected row stays visible on top of them.
 */
public class PresetTableViewBuilder {

    /** Column widths are weights. The table shares its width out in proportion to them. */
    private static final double NAME_WEIGHT = 240;
    private static final double COUNT_WEIGHT = 64;

    private static final String BOLD_CELL = "bold-cell";
    private static final String NUMBER = "num";
    private static final String CENTERED = "centered";
    private static final String GROUP_HEADER_ROW = "group-header-row";

    private static final String EXPLAIN_L = "Local applicants. Nationality is Malaysian.";
    private static final String EXPLAIN_I = "International applicants. Nationality is Non Malaysian.";
    private static final String EXPLAIN_APPLICATIONS = "Every applicant to the programme, whatever the decision.";
    private static final String EXPLAIN_OFFERS = "Applicants with decision UO, CO or OFFER.";
    private static final String EXPLAIN_CA = "Applicants with decision CA. CA and UA add up to Total Acceptances.";
    private static final String EXPLAIN_UA = "Applicants with decision UA. CA and UA add up to Total Acceptances.";
    private static final String EXPLAIN_TOTAL_ACCEPTANCES = "CA plus UA.";
    private static final String EXPLAIN_TOTAL = "Every decision for this programme added together.";

    /** Header text to the explanation shown on hover in the Local vs International table. */
    private static final Map<String, String> LIV_EXPLANATIONS = Map.ofEntries(
            Map.entry("L", EXPLAIN_L),
            Map.entry("I", EXPLAIN_I),
            Map.entry("Applications", EXPLAIN_APPLICATIONS),
            Map.entry("Offers", EXPLAIN_OFFERS),
            Map.entry("CA", EXPLAIN_CA),
            Map.entry("UA", EXPLAIN_UA),
            Map.entry("Total Acceptances", EXPLAIN_TOTAL_ACCEPTANCES));

    // ================================================================
    // LOCAL VS INTERNATIONAL TABLE
    // ================================================================

    /** Build a TableView for Local vs International data with sub-columns */
    public TableView<LocalVsInternationalRow> buildLIVTableView(
            ObservableList<LocalVsInternationalRow> data,
            String tableTitle) {

        TableView<LocalVsInternationalRow> tableView = newTable(data, LIV_EXPLANATIONS);
        tableView.getColumns().add(keyColumn(LocalVsInternationalRow::programmeProperty));

        tableView.getColumns().add(group("Applications",
                count("L", LocalVsInternationalRow::lApplicationsProperty),
                count("I", LocalVsInternationalRow::iApplicationsProperty)));
        tableView.getColumns().add(group("Offers",
                count("L", LocalVsInternationalRow::lOffersProperty),
                count("I", LocalVsInternationalRow::iOffersProperty)));
        tableView.getColumns().add(group("CA",
                count("L", LocalVsInternationalRow::lCAProperty),
                count("I", LocalVsInternationalRow::iCAProperty)));
        tableView.getColumns().add(group("UA",
                count("L", LocalVsInternationalRow::lUAProperty),
                count("I", LocalVsInternationalRow::iUAProperty)));
        tableView.getColumns().add(group("Total Acceptances",
                count("L", row -> new SimpleIntegerProperty(row.getTotalAcceptancesL())),
                count("I", row -> new SimpleIntegerProperty(row.getTotalAcceptancesI()))));

        tableView.setRowFactory(groupRows(LocalVsInternationalRow::isIsHeader));

        return tableView;
    }

    // ================================================================
    // PROGRAMME INTERESTS TABLE
    // ================================================================

    /**
     * Build a TableView for Programme Interests data. One column per decision code.
     */
    public TableView<ProgrammeInterestRow> buildPITableView(
            ObservableList<ProgrammeInterestRow> data,
            List<String> decisionCodes,
            String tableTitle) {

        Map<String, String> explanations = new java.util.HashMap<>();
        for (String decision : decisionCodes) {
            explanations.put(decision, "Applicants with decision " + decision + ".");
        }
        explanations.put("Total", EXPLAIN_TOTAL);

        TableView<ProgrammeInterestRow> tableView = newTable(data, explanations);
        tableView.getColumns().add(keyColumn(ProgrammeInterestRow::programmeProperty));

        for (String decision : decisionCodes) {
            tableView.getColumns().add(count(decision,
                    row -> new SimpleIntegerProperty(row.getCountForDecision(decision))));
        }

        TableColumn<ProgrammeInterestRow, Number> total = count("Total",
                row -> new SimpleIntegerProperty(row.getTotal()));
        total.getStyleClass().add(BOLD_CELL);
        tableView.getColumns().add(total);

        tableView.setRowFactory(groupRows(ProgrammeInterestRow::isIsHeader));

        return tableView;
    }

    // ================================================================
    // BUILDING BLOCKS
    // ================================================================

    private static <T> TableView<T> newTable(ObservableList<T> items, Map<String, String> explanations) {
        TableView<T> tableView = new TableView<>() {
            private boolean explained;

            @Override
            protected void layoutChildren() {
                super.layoutChildren();
                // Column headers only exist once the skin has laid the table out.
                if (!explained) {
                    explained = explainHeaders(this, explanations) > 0;
                }
            }
        };
        tableView.setItems(items);
        tableView.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        tableView.setPlaceholder(new Label("No data available"));
        return tableView;
    }

    private static <T> TableColumn<T, String> keyColumn(Function<T, ObservableValue<String>> values) {
        TableColumn<T, String> column = new TableColumn<>("Programme");
        column.getStyleClass().add(BOLD_CELL);
        column.setPrefWidth(NAME_WEIGHT);
        column.setCellValueFactory(cell -> values.apply(cell.getValue()));
        return column;
    }

    private static <T> TableColumn<T, Number> count(String title, Function<T, ObservableValue<Number>> values) {
        TableColumn<T, Number> column = new TableColumn<>(title);
        column.getStyleClass().add(NUMBER);
        column.setPrefWidth(COUNT_WEIGHT);
        column.setCellValueFactory(cell -> values.apply(cell.getValue()));
        return column;
    }

    @SafeVarargs
    private static <T> TableColumn<T, Number> group(String title, TableColumn<T, Number>... leaves) {
        TableColumn<T, Number> column = new TableColumn<>(title);
        column.getStyleClass().add(CENTERED);
        column.getColumns().addAll(leaves);
        return column;
    }

    /** Rows that open an intake group get the stylesheet's group header look. */
    private static <T> Callback<TableView<T>, TableRow<T>> groupRows(Predicate<T> isGroupHeader) {
        return view -> new TableRow<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove(GROUP_HEADER_ROW);
                if (item != null && !empty && isGroupHeader.test(item)) {
                    getStyleClass().add(GROUP_HEADER_ROW);
                }
            }
        };
    }

    /** Puts each explanation on the column header whose label carries the same text. Returns how many were set. */
    static int explainHeaders(TableView<?> table, Map<String, String> explanations) {
        int count = 0;
        for (Node header : table.lookupAll(".column-header")) {
            if (!(header instanceof Parent parent)) {
                continue;
            }
            for (Node child : parent.getChildrenUnmodifiable()) {
                if (child instanceof Label label && label.getText() != null) {
                    String explanation = explanations.get(label.getText());
                    if (explanation != null) {
                        Tooltip tooltip = new Tooltip(explanation);
                        tooltip.setWrapText(true);
                        tooltip.setMaxWidth(320);
                        Tooltip.install(header, tooltip);
                        count++;
                    }
                }
            }
        }
        return count;
    }
}
