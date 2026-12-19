package com.example.app.util;

import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Control;
import javafx.scene.control.TextInputDialog;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;

/**
 * Shared UI helpers: one stylesheet for every scene, and dialogs that are owned
 * by the window they belong to.
 */
public final class Ui {

    public static final String STYLESHEET = "/styles/app.css";

    private Ui() {
    }

    /** Creates a scene that already carries the shared stylesheet. */
    public static Scene scene(Parent root, double width, double height) {
        Scene scene = new Scene(root, width, height);
        addStylesheet(scene);
        return scene;
    }

    public static void addStylesheet(Scene scene) {
        String css = Objects.requireNonNull(Ui.class.getResource(STYLESHEET),
                "Missing stylesheet " + STYLESHEET).toExternalForm();
        if (!scene.getStylesheets().contains(css)) {
            scene.getStylesheets().add(css);
        }
    }

    /** The window that owns the given node, or null when the node is not shown. */
    public static Window ownerOf(Node node) {
        if (node == null || node.getScene() == null) {
            return null;
        }
        return node.getScene().getWindow();
    }

    /** The most recently focused showing stage, or null. */
    public static Window focusedWindow() {
        return Stage.getWindows().stream()
                .filter(w -> w instanceof Stage s && s.isShowing())
                .reduce((first, second) -> second)
                .orElse(null);
    }

    public static void showError(Window owner, String title, String content) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(content);
        show(alert, owner);
    }

    public static void showInfo(Window owner, String title, String content) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(content);
        show(alert, owner);
    }

    /** Confirmation with custom OK and Cancel labels. Returns true when OK was chosen. */
    public static boolean confirm(Window owner, String title, String content,
                                  String okLabel, String cancelLabel) {
        ButtonType ok = new ButtonType(okLabel, ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType(cancelLabel, ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(content);
        alert.getButtonTypes().setAll(ok, cancel);
        Optional<ButtonType> result = show(alert, owner);
        return result.isPresent() && result.get() == ok;
    }

    public static Optional<String> askText(Window owner, String title, String content, String initial) {
        TextInputDialog dialog = new TextInputDialog(initial == null ? "" : initial);
        dialog.setTitle(title);
        dialog.setHeaderText(null);
        dialog.setContentText(content);
        if (owner != null) {
            dialog.initOwner(owner);
        }
        return dialog.showAndWait();
    }

    private static Optional<ButtonType> show(Alert alert, Window owner) {
        if (owner != null) {
            alert.initOwner(owner);
            alert.initModality(Modality.WINDOW_MODAL);
        }
        return alert.showAndWait();
    }

    /** Loads a view with the shared stylesheet. Used for popup windows such as drill-downs. */
    public static FXMLLoader loader(String resource) {
        FXMLLoader loader = new FXMLLoader(Objects.requireNonNull(
                Ui.class.getResource(resource), "Missing view " + resource));
        return loader;
    }

    public static Parent load(String resource) throws IOException {
        FXMLLoader loader = loader(resource);
        Parent root = loader.load();
        // The controller travels with the root so callers can configure it after loading
        root.setUserData(loader.getController());
        return root;
    }

    /** The controller of a view loaded with {@link #load(String)}. */
    public static <T> T lastController(Parent view, Class<T> type) {
        return type.isInstance(view.getUserData()) ? type.cast(view.getUserData()) : null;
    }
}
