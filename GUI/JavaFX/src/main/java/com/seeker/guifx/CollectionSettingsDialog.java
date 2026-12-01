package com.seeker.guifx;

import com.seeker.collector.common.CollectionSettings;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.scene.layout.Priority;
import javafx.stage.Window;

/** Confirmation edits are deliberately kept in memory. */
final class CollectionSettingsDialog extends Dialog<CollectionSettings> {
    CollectionSettingsDialog(Window owner, String operation, CollectionSettings settings) {
        if (owner != null) initOwner(owner);
        setTitle(operation + " settings");
        setHeaderText("Confirm settings for this run. Changes will not be saved.");
        setResizable(true);
        var editor = new CollectionSettingsPane(settings);
        var error = new Label();
        error.setWrapText(true);
        var scroll = new ScrollPane(editor);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        getDialogPane().setContent(new VBox(8, scroll, error));
        editor.lookupAll(".titled-pane").forEach(node ->
                ((TitledPane) node).expandedProperty().addListener((obs, old, expanded) ->
                        Platform.runLater(this::fitHeight)));
        getDialogPane().widthProperty().addListener((obs, old, width) ->
                Platform.runLater(this::fitHeight));
        setOnShown(event -> fitHeight());
        var confirm = new ButtonType("Confirm", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(confirm, ButtonType.CANCEL);
        getDialogPane().lookupButton(confirm).addEventFilter(ActionEvent.ACTION, event -> {
            try { editor.settings(); }
            catch (IllegalArgumentException ex) { error.setText(ex.getMessage()); event.consume(); }
        });
        setResultConverter(button -> button == confirm ? editor.settings() : null);
    }

    private void fitHeight() {
        if (isShowing()) WindowSupport.fitHeight(getDialogPane().getScene().getWindow(), getDialogPane());
    }
}
