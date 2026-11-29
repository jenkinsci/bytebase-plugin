package io.jenkins.plugins.bytebase;

import static io.jenkins.plugins.bytebase.BytebaseClient.object;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.Api;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.PLAN;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.PROJECT;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.ROLLOUT;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.STAGE;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.TARGET;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.configure;
import static org.junit.jupiter.api.Assertions.*;

import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import java.util.List;
import net.sf.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class BytebaseInspectionTest {
    @Test
    void nativeInspectionPreservesLabGuardsAndRedactsInstanceSecrets(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            JSONObject database = object(
                    "name",
                    TARGET,
                    "project",
                    PROJECT,
                    "state",
                    "ACTIVE",
                    "effectiveEnvironment",
                    "environments/test",
                    "syncStatus",
                    "OK");
            JSONObject instance = object(
                    "name",
                    "instances/example",
                    "engine",
                    "ORACLE",
                    "state",
                    "ACTIVE",
                    "dataSources",
                    List.of(object(
                            "type",
                            "ADMIN",
                            "username",
                            "ADMIN",
                            "host",
                            "lab.invalid",
                            "port",
                            "1521",
                            "serviceName",
                            "LAB",
                            "password",
                            "do-not-save-secret")));
            JSONObject rollout = object(
                    "name",
                    ROLLOUT,
                    "stages",
                    List.of(object(
                            "name",
                            STAGE,
                            "environment",
                            "environments/test",
                            "tasks",
                            List.of(object(
                                    "name",
                                    STAGE + "/tasks/1",
                                    "target",
                                    TARGET,
                                    "type",
                                    "DATABASE_MIGRATE",
                                    "status",
                                    "NOT_STARTED")))));
            api.handler = (method, body) -> switch (method) {
                case "GetDatabase" -> database;
                case "GetInstance" -> instance;
                case "GetRollout" -> rollout;
                default -> api.normal(method, body);
            };
            FreeStyleProject job = j.createFreeStyleProject();
            BytebaseBuilder inspect = new BytebaseBuilder("test", "inspect", PROJECT);
            inspect.setTargets(TARGET);
            inspect.setTargetStage("environments/test");
            inspect.setExpectedHost("lab.invalid");
            inspect.setExpectedPort("1521");
            inspect.setExpectedService("LAB");
            job.getBuildersList().add(inspect);
            FreeStyleBuild build = j.buildAndAssertSuccess(job);
            assertFalse(build.getAction(BytebaseResultAction.class).getReport().contains("do-not-save-secret"));
            assertFalse(j.jenkins
                    .getWorkspaceFor(job)
                    .child("bytebase-result.json")
                    .readToString()
                    .contains("do-not-save-secret"));
            database.put("project", "projects/other");
            j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            database.put("project", PROJECT);
            instance.getJSONArray("dataSources").getJSONObject(0).put("host", "wrong.invalid");
            j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            inspect.setInspectionMode("ready");
            inspect.setPlan(PLAN);
            j.buildAndAssertSuccess(job);
            JSONObject task = rollout.getJSONArray("stages")
                    .getJSONObject(0)
                    .getJSONArray("tasks")
                    .getJSONObject(0);
            task.put("status", "DONE");
            j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            inspect.setInspectionMode("done");
            j.buildAndAssertSuccess(job);
            task.put("status", "SKIPPED");
            j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            task.put("status", "DONE");
            task.put("target", "instances/example/databases/other");
            j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            rollout.put("stages", List.of());
            j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            assertTrue(api.mutations().isEmpty());
        }
    }
}
