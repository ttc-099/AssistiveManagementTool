package com.example.app.controller;

import com.example.app.service.addTools.countries.CountryAnalyserService.CourseBreakdown;
import com.example.app.service.addTools.countries.CountryAnalyserService.CourseCount;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.stage.Stage;

/** Course breakdown for one country, opened from the Country Analyser tables. */
public class CountryDrillDownController {

    @FXML private Label titleLabel;
    @FXML private Label summaryLabel;
    @FXML private Label totalApplicationsLabel;
    @FXML private Label totalOffersLabel;
    @FXML private Label totalAcceptsLabel;
    @FXML private TableView<CourseCount> courseTable;
    @FXML private TableColumn<CourseCount, Number> rankCol;
    @FXML private TableColumn<CourseCount, String> courseCodeCol;
    @FXML private TableColumn<CourseCount, String> courseNameCol;
    @FXML private TableColumn<CourseCount, String> intakeCol;
    @FXML private TableColumn<CourseCount, Number> applicationsCol;
    @FXML private TableColumn<CourseCount, Number> offersCol;
    @FXML private TableColumn<CourseCount, Number> acceptsCol;

    @FXML
    public void initialize() {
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
        courseCodeCol.setCellValueFactory(c -> text(c.getValue() == null ? null : c.getValue().getCourseCode()));
        courseNameCol.setCellValueFactory(c -> text(c.getValue() == null ? null : c.getValue().getCourseName()));
        intakeCol.setCellValueFactory(c -> text(c.getValue() == null ? null : c.getValue().getIntake()));
        applicationsCol.setCellValueFactory(c -> new SimpleIntegerProperty(
                c.getValue() == null ? 0 : c.getValue().getApplications()));
        offersCol.setCellValueFactory(c -> new SimpleIntegerProperty(
                c.getValue() == null ? 0 : c.getValue().getOffers()));
        acceptsCol.setCellValueFactory(c -> new SimpleIntegerProperty(
                c.getValue() == null ? 0 : c.getValue().getAccepts()));

        applicationsCol.setSortType(TableColumn.SortType.DESCENDING);
        courseTable.getSortOrder().add(applicationsCol);
        courseTable.setPlaceholder(new Label("No course data for this country."));
    }

    private static SimpleStringProperty text(String value) {
        return new SimpleStringProperty(value == null ? "" : value);
    }

    public void setBreakdown(CourseBreakdown breakdown) {
        if (breakdown == null) return;

        titleLabel.setText(breakdown.getCountry() + " in " + breakdown.getSheetName());
        summaryLabel.setText("Applicants from " + breakdown.getCountry() + " by course"
                + (breakdown.getIntakes().isEmpty() ? "" : ", intake " + breakdown.getIntakeDisplay()) + ".");
        courseTable.getItems().setAll(FXCollections.observableArrayList(breakdown.getCourseCounts()));
        courseTable.sort();

        totalApplicationsLabel.setText(String.valueOf(breakdown.getTotalStudents()));
        totalOffersLabel.setText(String.valueOf(breakdown.getTotalOffers()));
        totalAcceptsLabel.setText(String.valueOf(breakdown.getTotalAccepts()));

        // Only the FY data sheet records an intake per course
        intakeCol.setVisible("FY data".equals(breakdown.getSheetName()));
    }

    @FXML
    private void handleClose() {
        if (titleLabel.getScene() != null && titleLabel.getScene().getWindow() instanceof Stage stage) {
            stage.close();
        }
    }
}
