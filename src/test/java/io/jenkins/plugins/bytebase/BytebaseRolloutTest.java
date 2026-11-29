package io.jenkins.plugins.bytebase;

import static io.jenkins.plugins.bytebase.BytebaseClient.object;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.Api;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.PLAN;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.ROLLOUT;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.STAGE;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.configure;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.options;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.sql;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.stage;
import static org.junit.jupiter.api.Assertions.*;

import hudson.FilePath;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class BytebaseRolloutTest {
    @Test
    void rolloutCreatesResourcesAndStopsAtTargetStage(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            AtomicInteger started = new AtomicInteger();
            api.handler = (method, body) -> {
                if (method.equals("GetRollout")) {
                    return object(
                            "name",
                            ROLLOUT,
                            "stages",
                            List.of(
                                    stage("test", started.get() > 0 ? "DONE" : "NOT_STARTED"),
                                    stage("prod", "NOT_STARTED")));
                }
                if (method.equals("BatchRunTasks")) {
                    started.incrementAndGet();
                }
                return api.normal(method, body);
            };
            FreeStyleProject job = j.createFreeStyleProject();
            BytebaseBuilder options = options("rollout");
            options.setTargetStage("environments/test");
            options.setPollIntervalSeconds(1);
            options.setVcsType("GITLAB");
            options.setVcsUrl("https://git.example.com/team/database/commit/example");
            job.getBuildersList().add(options);
            sql(j.jenkins.getWorkspaceFor(job));
            FreeStyleBuild build = j.buildAndAssertSuccess(job);
            assertEquals(1, started.get());
            assertEquals(STAGE, api.bodies("BatchRunTasks").get(0).getString("parent"));
            assertEquals(
                    List.of("CreateRelease", "CreatePlan", "CreateRollout"),
                    api.mutations().subList(0, 3));
            JSONObject result = JSONObject.fromObject(
                    j.jenkins.getWorkspaceFor(job).child("bytebase-result.json").readToString());
            assertEquals(ROLLOUT, result.getString("rollout"));
            assertEquals(PLAN, result.getString("plan"));
            assertEquals(
                    "GITLAB",
                    api.bodies("CreateRelease")
                            .get(0)
                            .getJSONObject("release")
                            .getJSONObject("vcsSource")
                            .getString("vcsType"));
            j.assertLogContains("stage complete: environments/test", build);
        }
    }

    @Test
    void existingPlanIgnoresFilesAndMissingTargetDoesNotStartTasks(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            FreeStyleProject job = j.createFreeStyleProject();
            BytebaseBuilder options = options("rollout");
            options.setPlan(PLAN);
            options.setFilePattern("../ignored");
            options.setTargets("ignored");
            job.getBuildersList().add(options);
            j.buildAndAssertSuccess(job);
            assertEquals(List.of("CreateRollout"), api.mutations());
            assertTrue(api.bodies("GetRollout").isEmpty());
            options.setTargetStage("environments/missing");
            FreeStyleBuild failed = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            j.assertLogContains("Target environment does not exist", failed);
            assertTrue(api.bodies("BatchRunTasks").isEmpty());
        }
    }

    @Test
    void declarativeFilesMergeOnlyDuringRollout(JenkinsRule j) throws Exception {
        FilePath workspace =
                new FilePath(Files.createTempDirectory("bytebase-workspace").toFile());
        try {
            workspace.child("schema/a.sql").write("CREATE SCHEMA public;", "UTF-8");
            workspace.child("schema/b.sql").write("CREATE TABLE public.example(id int);", "UTF-8");
            BytebaseBuilder options = options("check");
            options.setDeclarative(true);
            options.setFilePattern("schema/*.sql");
            JSONArray checked = WorkspaceFiles.collect(workspace, options, hudson.model.TaskListener.NULL);
            assertEquals(2, checked.size());
            BytebaseBuilder rollout = options("rollout");
            rollout.setDeclarative(true);
            rollout.setFilePattern("schema/*.sql");
            JSONArray merged = WorkspaceFiles.collect(workspace, rollout, hudson.model.TaskListener.NULL);
            assertEquals(1, merged.size());
            assertEquals(
                    "CREATE SCHEMA public;\nCREATE TABLE public.example(id int);",
                    new String(
                            Base64.getDecoder().decode(merged.getJSONObject(0).getString("statement")),
                            StandardCharsets.UTF_8));
        } finally {
            workspace.deleteRecursive();
        }
    }

    @Test
    void timeoutCancelsTaskRunsAcrossPagesAndPreservesResources(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            api.handler = (method, body) -> {
                if (method.equals("GetRollout")) {
                    return object("name", ROLLOUT, "stages", List.of(stage("test", "RUNNING")));
                }
                if (method.equals("ListTaskRuns")) {
                    boolean first = body.optString("pageToken").isEmpty();
                    return object(
                            "taskRuns",
                            List.of(object(
                                    "name",
                                    (first ? STAGE : ROLLOUT + "/stages/prod") + "/tasks/1/taskRuns/1",
                                    "status",
                                    first ? "RUNNING" : "PENDING")),
                            "nextPageToken",
                            first ? "next" : "");
                }
                return api.normal(method, body);
            };
            FreeStyleProject job = j.createFreeStyleProject();
            BytebaseBuilder options = options("rollout");
            options.setPlan(PLAN);
            options.setTargetStage("environments/test");
            options.setPollIntervalSeconds(1);
            options.setWaitTimeoutSeconds(1);
            job.getBuildersList().add(options);
            FreeStyleBuild build = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            j.assertLogContains("Timed out", build);
            assertEquals(2, api.bodies("ListTaskRuns").size());
            assertEquals(2, api.bodies("BatchCancelTaskRuns").size());
            assertTrue(build.getAction(BytebaseResultAction.class).getReport().contains(ROLLOUT));
        }
    }

    @Test
    void failedTaskFailsBuildAndAbortCancelsRunningTasks(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            api.handler = (method, body) -> method.equals("GetRollout")
                    ? object("stages", List.of(stage("test", "FAILED")))
                    : api.normal(method, body);
            FreeStyleProject job = j.createFreeStyleProject();
            BytebaseBuilder options = options("rollout");
            options.setPlan(PLAN);
            options.setTargetStage("environments/test");
            options.setPollIntervalSeconds(1);
            job.getBuildersList().add(options);
            j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            api.handler = (method, body) -> {
                if (method.equals("GetRollout")) {
                    return object("stages", List.of(stage("test", "RUNNING")));
                }
                if (method.equals("ListTaskRuns")) {
                    return object(
                            "taskRuns", List.of(object("name", STAGE + "/tasks/1/taskRuns/1", "status", "RUNNING")));
                }
                return api.normal(method, body);
            };
            api.requests.clear();
            var future = job.scheduleBuild2(0);
            FreeStyleBuild build = future.waitForStart();
            j.waitForMessage("Bytebase rollout:", build);
            while (api.bodies("GetRollout").isEmpty()) {
                Thread.sleep(50);
            }
            build.getExecutor().interrupt();
            j.assertBuildStatus(Result.ABORTED, j.waitForCompletion(build));
            assertEquals(1, api.bodies("BatchCancelTaskRuns").size());
        }
    }
}
