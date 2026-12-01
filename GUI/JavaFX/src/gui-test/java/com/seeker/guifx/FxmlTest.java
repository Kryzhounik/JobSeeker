package com.seeker.guifx;

import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.Button;
import javafx.scene.control.SplitMenuButton;
import javafx.scene.layout.HBox;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class FxmlTest {
    @BeforeAll static void startJavaFx() { Platform.startup(() -> { }); }
    @AfterAll static void stopJavaFx() { Platform.exit(); }

    @Test void toolbarStructureAndHandlersArePresent() throws Exception {
        FxTestSupport.run(() -> {
            FXMLLoader loader = loadView();
                Button open = (Button) node(loader, "openButton");
                Button eval = (Button) node(loader, "chatEvalButton");
                Button letter = (Button) node(loader, "letterButton");
                SplitMenuButton applyAction = (SplitMenuButton) node(loader, "applyButton");
                var sourceActions = ((HBox) open.getParent()).getChildren();
                int index = sourceActions.indexOf(open);
                if (!sourceActions.subList(index, index + 4).equals(java.util.List.of(open, eval, letter, applyAction))
                        || letter.getOnAction() == null) {
                    throw new AssertionError("Source action order or Letter handler is incorrect");
                }
                org.junit.jupiter.api.Assertions.assertEquals("Apply by URL...", applyAction.getItems().getFirst().getText());
                org.junit.jupiter.api.Assertions.assertNotNull(applyAction.getItems().getFirst().getOnAction());
                org.junit.jupiter.api.Assertions.assertFalse(applyAction.isDisabled());
                applyAction.fire();
                org.junit.jupiter.api.Assertions.assertTrue(((HBox) node(loader, "backgroundProcessDocks")).getChildren().isEmpty());
                Button batch = (Button) node(loader, "batchButton");
                Button collect = (Button) node(loader, "collectButton");
                Button recommendations = (Button) node(loader, "recommendationsButton");
                Button config = (Button) node(loader, "configButton");
                Button runs = (Button) node(loader, "runsButton");
                Button companies = (Button) node(loader, "companiesButton");
                Button refresh = (Button) node(loader, "refreshButton");
                HBox statusFilters = (HBox) node(loader, "statusFilters");
                if (statusFilters.getSpacing() < 16) {
                    throw new AssertionError("Status checkboxes are not visually separated");
                }
                javafx.scene.control.Label statusLabel = (javafx.scene.control.Label) node(loader, "statusLabel");
                Button blackTitles = (Button) node(loader, "blackTitlesButton");
                if (!(statusLabel.getParent() instanceof WindowStatusBar footer)
                        || footer.getStatus() != statusLabel || footer.getLeft() != blackTitles) {
                    throw new AssertionError("Main window does not use the shared status bar");
                }
                Button refilter = (Button) node(loader, "refilterButton");
                Button refilterDetail = (Button) node(loader, "refilterDetailButton");
                HBox collectionGroup = (HBox) batch.getParent();
                HBox refilterGroup = (HBox) refilter.getParent();
                HBox actions = (HBox) collectionGroup.getParent();
                HBox filters = (HBox) refresh.getParent();
                if (actions.getChildren().getFirst() != collectionGroup
                        || !collectionGroup.getChildren().equals(java.util.List.of(batch, collect, recommendations))
                        || recommendations.getOnAction() == null
                        || !refilterGroup.getChildren().equals(java.util.List.of(refilter, refilterDetail))
                        || !collectionGroup.getStyleClass().contains("toolbar-button-group")
                        || !refilterGroup.getStyleClass().contains("toolbar-button-group")
                        || actions.getChildren().getLast() != config
                        || actions.getChildren().indexOf(runs) + 1 != actions.getChildren().indexOf(companies)
                        || !runs.getText().equals("Runs") || runs.getOnAction() == null
                        || actions == filters || filters.getChildren().getFirst() != refresh
                        || batch.getOnAction() == null
                        || !batch.getStyleClass().containsAll(java.util.List.of("collect-button", "batch-button"))
                        || node(loader, "searchButton") != null) {
                    throw new AssertionError("Toolbar order or Batch action/style changed");
                }
            return null;
        });
    }

    @Test void applyBusyStateDoesNotDisableUnrelatedActions() throws Exception {
        FxTestSupport.run(() -> {
            checkApplyIsolation(loadView());
            return null;
        });
    }

    @Test void duplicateTitlesStayIndentedAndSortingPreservesSelection() throws Exception {
        FxTestSupport.run(() -> {
            checkDuplicateTitles();
            return null;
        });
    }

    private static FXMLLoader loadView() throws Exception {
        FXMLLoader loader = new FXMLLoader(FxmlTest.class.getResource("/com/seeker/guifx/main-view.fxml"));
        javafx.scene.Parent root = loader.load();
        new javafx.scene.Scene(root, 1440, 900);
        root.applyCss();
        root.layout();
        return loader;
    }

    private static void checkApplyIsolation(FXMLLoader loader) throws Exception {
        MainController controller = loader.getController();
        JobRecord job = ClientData.readResponse("""
                {"job_id":123,"source_url":"https://example.com/job","easy_apply":false}
                """, JobRecord.class);
        JobDetailController detailController = (JobDetailController) loader.getNamespace().get("jobDetailController");
        set(detailController, "selectedJob", job);
        set(detailController, "detailLoadedJobId", 123);
        var actionsField = MainController.class.getDeclaredField("jobActions");
        actionsField.setAccessible(true);
        Object actions = actionsField.get(controller);
        set(actions, "applyRunning", true);
        var buttons = MainController.class.getDeclaredMethod("setOperationButtonsDisabled", boolean.class);
        buttons.setAccessible(true);
        buttons.invoke(controller, false);
        SplitMenuButton apply = (SplitMenuButton) node(loader, "applyButton");
        for (String name : java.util.List.of("linkedinCheckButton", "refilterButton", "refilterDetailButton")) {
            if (((Button) node(loader, name)).isDisabled()) {
                throw new AssertionError("Apply disabled unrelated action: " + name);
            }
        }
        if (((javafx.scene.Node) node(loader, "statusActions")).isDisabled()
                || !apply.isDisabled()) {
            throw new AssertionError("Apply did not isolate its own busy state");
        }
        var detail = JobDetailController.class.getDeclaredMethod("setDetailEnabled", boolean.class);
        detail.setAccessible(true);
        detail.invoke(detailController, true);
        if (!apply.isDisabled()) throw new AssertionError("Detail refresh re-enabled active Apply");
        set(actions, "applyRunning", false);
        buttons.invoke(controller, true);
        if (apply.isDisabled()) throw new AssertionError("Unrelated operation disabled Apply");
    }

    private static javafx.scene.Node node(FXMLLoader loader, String id) {
        return loader.<javafx.scene.Parent>getRoot().lookup("#" + id);
    }

    private static void set(Object controller, String name, Object value) throws Exception {
        var field = controller.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(controller, value);
    }

    private static void checkDuplicateTitles() throws Exception {
        var table = new javafx.scene.control.TableView<JobRecord>();
        var title = new javafx.scene.control.TableColumn<JobRecord, String>("Title");
        title.setPrefWidth(350);
        title.setCellValueFactory(value -> new javafx.beans.property.ReadOnlyStringWrapper(value.getValue().title()));
        TitleTextCell.install(title, value -> { }, row -> row.duplicateParent() != null);
        table.getColumns().add(title);
        var child = ClientData.readResponse("""
                {"job_id":1,"title":"Duplicate","duplicate_parent":{"job_id":2,"title":"Parent"}}
                """, JobRecord.class);
        table.getItems().setAll(JobRows.sorted(java.util.List.of(child), null));
        var root = new javafx.scene.layout.StackPane(table);
        new javafx.scene.Scene(root, 400, 240);
        root.resize(400, 240);
        root.applyCss();
        root.layout();
        var fields = root.lookupAll(".title-text-cell").stream()
                .map(javafx.scene.control.TextField.class::cast).toList();
        var parentField = fields.stream().filter(field -> field.getText().equals("Parent")).findFirst().orElseThrow();
        var childField = fields.stream().filter(field -> field.getText().equals("Duplicate")).findFirst().orElseThrow();
        if (childField.localToScene(0, 0).getX() <= parentField.localToScene(0, 0).getX()
                || root.lookupAll(".label").stream().noneMatch(node ->
                        node instanceof javafx.scene.control.Label label && label.getText().equals("\u21b3"))) {
            throw new AssertionError("Duplicate title has no visible indentation/marker");
        }
        table.getItems().add(ClientData.readResponse("{\"job_id\":3,\"title\":\"Other\"}", JobRecord.class));
        table.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        table.setSortPolicy(view -> { JobRows.sort(view.getItems(), view.getComparator()); return true; });
        table.getSortOrder().setAll(title);
        for (int pass = 0; pass < 8; pass++) {
            table.getSelectionModel().clearAndSelect(pass % table.getItems().size());
            JobRecord selected = table.getSelectionModel().getSelectedItem();
            title.setSortType(pass % 2 == 0 ? javafx.scene.control.TableColumn.SortType.DESCENDING
                    : javafx.scene.control.TableColumn.SortType.ASCENDING);
            table.sort();
            root.layout();
            var selection = table.getSelectionModel();
            if (selection.getSelectedItem() != selected || selection.getSelectedIndices().size() != 1
                    || table.getItems().get(selection.getSelectedIndices().getFirst()) != selected) {
                throw new AssertionError("Sorting desynchronized selected item and indices");
            }
            for (var node : table.lookupAll(".table-row-cell")) {
                if (node instanceof javafx.scene.control.TableRow<?> row && !row.isEmpty()
                        && row.isSelected() != selection.isSelected(row.getIndex())) {
                    throw new AssertionError("Selected row rendering is stale");
                }
            }
        }
    }
}
