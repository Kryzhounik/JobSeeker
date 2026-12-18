package com.seeker.guifx;

import com.seeker.api.DriverApi;
import com.seeker.applier.ApplierRunner;
import com.seeker.chatevaluator.GptEvaluation;

import javafx.concurrent.Task;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SplitMenuButton;
import javafx.scene.control.TextInputDialog;

import java.util.function.Consumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class JobActionsController {
    record Controls(SplitMenuButton apply, MenuItem applyByUrl, Button eval, Button letter) { }

    private final Controls controls;
    private final BackgroundProcessPane.Area backgroundProcesses;
    private final java.util.function.Supplier<JobRecord> selection;
    private final java.util.function.Supplier<DriverApi> api;
    private final Consumer<String> message;
    private final Runnable refreshJobs;
    private boolean detailEnabled;
    private boolean applyRunning, chatEvalRunning, letterRunning;
    private Task<ApplierRunner.Result> applyTask;
    private Task<GptEvaluation.Result> chatEvalTask;
    private ApplyProgressPane applyProgress;
    private GptEvaluationProgressPane chatEvalProgress, letterProgress;
    private final ExecutorService applyExecutor = executor("gui-application-preparation");
    private final ExecutorService chatEvalExecutor = executor("gui-gpt-evaluation");
    private final ExecutorService letterExecutor = executor("gui-cover-letter");

    JobActionsController(Controls controls, BackgroundProcessPane.Area backgroundProcesses,
                         java.util.function.Supplier<JobRecord> selection,
                         java.util.function.Supplier<DriverApi> api, Consumer<String> message,
                         Runnable refreshJobs) {
        this.controls = controls;
        this.backgroundProcesses = backgroundProcesses;
        this.selection = selection;
        this.api = api;
        this.message = message;
        this.refreshJobs = refreshJobs;
        controls.applyByUrl().setOnAction(event -> promptApplyUrl());
        refreshButtons();
    }

    void setDetailEnabled(boolean enabled) {
        detailEnabled = enabled;
        refreshButtons();
    }

    void refreshButtons() {
        JobRecord job = selection.get();
        boolean unavailable = !detailEnabled || job == null;
        controls.letter().setDisable(unavailable || letterRunning);
        controls.apply().setDisable(applyRunning);
        controls.applyByUrl().setDisable(applyRunning || api.get() == null);
        controls.apply().pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("selection-unavailable"),
                unavailable || job.sourceUrl().isBlank() || job.easyApply());
        controls.eval().setDisable(unavailable || chatEvalRunning || job.sourceUrl().isBlank());
    }

    private static ExecutorService executor(String name) {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    void startApply() {
        JobRecord job = selection.get();
        if (!detailEnabled || job == null || job.sourceUrl().isBlank() || job.easyApply()) return;
        startApply(job.sourceUrl());
    }

    private void promptApplyUrl() {
        if (applyRunning || api.get() == null) return;
        var dialog = new TextInputDialog();
        dialog.initOwner(controls.apply().getScene().getWindow());
        dialog.setTitle("Apply by URL");
        dialog.setHeaderText("Vacancy URL");
        dialog.setContentText("URL:");
        dialog.getEditor().setPromptText("https://...");
        dialog.getDialogPane().lookupButton(ButtonType.OK).disableProperty().bind(
                javafx.beans.binding.Bindings.createBooleanBinding(
                        () -> dialog.getEditor().getText().isBlank(), dialog.getEditor().textProperty()));
        dialog.showAndWait().map(String::strip).ifPresent(this::startApply);
    }

    private void startApply(String url) {
        if (applyRunning || api.get() == null) return;
        applyRunning = true;
        refreshButtons();
        if (applyProgress == null) applyProgress = new ApplyProgressPane(backgroundProcesses);
        ApplyProgressPane progressPane = applyProgress;
        progressPane.begin(url);
        Task<ApplierRunner.Result> task = new Task<>() {
            @Override protected ApplierRunner.Result call() throws Exception {
                return api.get().prepareApplication(url);
            }
        };
        applyTask = task;
        task.setOnSucceeded(event -> {
            applyRunning = false;
            applyTask = null;
            refreshButtons();
            ApplierRunner.Result result = task.getValue();
            progressPane.complete(result);
            message.accept("Apply: " + result.status());
        });
        task.setOnFailed(event -> {
            applyRunning = false;
            applyTask = null;
            refreshButtons();
            progressPane.fail(task.getException());
            message.accept("Application preparation failed");
        });
        applyExecutor.execute(task);
    }

    void startChatEval() {
        JobRecord job = selection.get();
        if (chatEvalRunning || api.get() == null || job == null || job.sourceUrl().isBlank()) return;
        startChatEval(job.jobId(), job.sourceUrl(), false);
    }

    private void startChatEval(int jobId, String url, boolean sendText) {
        if (chatEvalRunning || api.get() == null) return;
        chatEvalRunning = true;
        refreshButtons();
        if (chatEvalProgress == null) chatEvalProgress = new GptEvaluationProgressPane(backgroundProcesses);
        GptEvaluationProgressPane progressPane = chatEvalProgress;
        progressPane.setOnSendText(() -> startChatEval(jobId, url, true));
        progressPane.begin(url, sendText);
        Task<GptEvaluation.Result> task = new Task<>() {
            @Override protected GptEvaluation.Result call() throws Exception {
                return sendText ? api.get().evaluateTextWithChatGPT(jobId)
                        : api.get().evaluateWithChatGPT(url, jobId);
            }
        };
        chatEvalTask = task;
        task.setOnSucceeded(event -> {
            chatEvalRunning = false;
            chatEvalTask = null;
            refreshButtons();
            GptEvaluation.Result result = task.getValue();
            progressPane.complete(result);
            refreshJobs.run();
        });
        task.setOnFailed(event -> {
            chatEvalRunning = false;
            chatEvalTask = null;
            refreshButtons();
            Throwable error = task.getException();
            progressPane.fail(error);
        });
        chatEvalExecutor.execute(task);
    }

    void startLetter() {
        JobRecord job = selection.get();
        if (letterRunning || job == null || api.get() == null) return;
        letterRunning = true;
        refreshButtons();
        if (letterProgress == null) letterProgress = new GptEvaluationProgressPane(backgroundProcesses, "Letter");
        letterProgress.begin(job.sourceUrl());
        Task<String> task = new Task<>() {
            @Override protected String call() throws Exception { return api.get().coverLetter(job.jobId()); }
        };
        task.setOnSucceeded(event -> {
            letterRunning = false;
            refreshButtons();
            letterProgress.complete(task.getValue());
        });
        task.setOnFailed(event -> {
            letterRunning = false;
            refreshButtons();
            letterProgress.fail(task.getException());
        });
        letterExecutor.execute(task);
    }

    void shutdown() {
        if (applyTask != null) applyTask.cancel(true);
        if (chatEvalTask != null) chatEvalTask.cancel(true);
        applyExecutor.shutdownNow();
        chatEvalExecutor.shutdownNow();
        letterExecutor.shutdownNow();
    }
}

