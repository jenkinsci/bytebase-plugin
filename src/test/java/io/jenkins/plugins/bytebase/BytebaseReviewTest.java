package io.jenkins.plugins.bytebase;

import static io.jenkins.plugins.bytebase.BytebaseClient.object;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.Api;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.ROLLOUT;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.TARGET;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.configure;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.options;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.sql;
import static org.junit.jupiter.api.Assertions.*;

import hudson.AbortException;
import hudson.FilePath;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;
import net.sf.json.JSONObject;
import org.htmlunit.html.HtmlElement;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class BytebaseReviewTest {
    @Test
    void pipelineChecksOnAgentAndPersistsOutputBeforeQualityGate(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            api.handler = (method, body) -> method.equals("CheckRelease")
                    ? object(
                            "results",
                            List.of(object(
                                    "file",
                                    "V3__add_source_system.sql",
                                    "target",
                                    TARGET,
                                    "advices",
                                    List.of(object("status", "ERROR", "title", "<b>Example policy</b>")))))
                    : api.normal(method, body);
            j.createOnlineSlave();
            WorkflowJob job = j.createProject(WorkflowJob.class);
            job.setDefinition(new CpsFlowDefinition("""
                    node('!built-in') {
                      writeFile file: 'migrations/V3__add_source_system.sql', text: 'ALTER TABLE public.example ADD COLUMN source_system text;'
                      try {
                        bytebase serverName: 'test', command: 'check', project: 'projects/example',
                          targets: 'instances/example/databases/example', filePattern: 'migrations/**/*.sql', checkRelease: 'FAIL_ON_ERROR'
                      } finally { archiveArtifacts artifacts: 'bytebase-result.json' }
                    }
                    """, true));
            WorkflowRun build = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            j.assertLogContains("SQL quality gate failed", build);
            assertEquals(1, build.getArtifacts().size());
            assertNotNull(build.getAction(BytebaseResultAction.class));
            assertTrue(build.getAction(BytebaseResultAction.class).getReport().contains("Example policy"));
            try (var web = j.createWebClient()) {
                var page = web.getPage(build, "bytebase/");
                assertTrue(
                        page.asNormalizedText()
                                .contains(
                                        "Each report starts with the Bytebase command, followed by its JSON output as plain text."));
                HtmlElement report = page.getFirstByXPath("//pre");
                assertTrue(report.getTextContent().startsWith("check\n"));
                assertTrue(report.getTextContent().contains("<b>Example policy"));
                assertNull(report.getFirstByXPath(".//b"));
            }
            JSONObject request = api.bodies("CheckRelease").get(0);
            JSONObject file =
                    request.getJSONObject("release").getJSONArray("files").getJSONObject(0);
            assertEquals("3", file.getString("version"));
            assertTrue(new String(Base64.getDecoder().decode(file.getString("statement")), StandardCharsets.UTF_8)
                    .contains("source_system"));
            assertFalse(JenkinsRule.getLog(build).contains("account-secret"));
        }
    }

    @Test
    void warningAndErrorQualityGatesAndMultipleReports(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            FreeStyleProject job = j.createFreeStyleProject();
            sql(j.jenkins.getWorkspaceFor(job));
            for (String severity : List.of("WARNING", "ERROR")) {
                api.handler = (method, body) -> method.equals("CheckRelease")
                        ? object("results", List.of(object("advices", List.of(object("status", severity)))))
                        : api.normal(method, body);
                for (String gate : List.of("SKIP", "FAIL_ON_ERROR", "FAIL_ON_WARNING")) {
                    BytebaseBuilder options = options("check");
                    options.setCheckRelease(gate);
                    job.getBuildersList().clear();
                    job.getBuildersList().add(options);
                    boolean fails =
                            !gate.equals("SKIP") && (severity.equals("ERROR") || gate.equals("FAIL_ON_WARNING"));
                    FreeStyleBuild build =
                            j.assertBuildStatus(fails ? Result.FAILURE : Result.SUCCESS, job.scheduleBuild2(0));
                    assertTrue(build.getAction(BytebaseResultAction.class)
                            .getReport()
                            .contains(severity));
                    assertTrue(j.jenkins
                            .getWorkspaceFor(job)
                            .child("bytebase-result.json")
                            .readToString()
                            .contains(severity));
                }
            }
            api.handler = api::normal;
            WorkflowJob pipeline = j.createProject(WorkflowJob.class);
            pipeline.setDefinition(new CpsFlowDefinition("""
                    node {
                      writeFile file: 'V1.sql', text: 'CREATE TABLE public.example(id int);'
                      bytebase serverName: 'test', command: 'check', project: 'projects/example',
                        targets: 'instances/example/databases/example', filePattern: '*.sql'
                      bytebase serverName: 'test', command: 'rollout', project: 'projects/example', plan: 'projects/example/plans/12'
                    }
                    """, true));
            WorkflowRun build = j.buildAndAssertSuccess(pipeline);
            assertEquals(1, build.getActions(BytebaseResultAction.class).size());
            String report = build.getAction(BytebaseResultAction.class).getReport();
            assertTrue(report.contains("checkResults"));
            assertTrue(report.contains(ROLLOUT));
        }
    }

    @Test
    void validatesWorkspaceAndTargetBoundaries(JenkinsRule j) throws Exception {
        assertThrows(AbortException.class, () -> WorkspaceFiles.validateRelative("../secret.sql"));
        assertThrows(AbortException.class, () -> WorkspaceFiles.validateRelative("/tmp/secret.sql"));
        BytebaseBuilder mixed = options("check");
        mixed.setTargets(TARGET + ",projects/example/databaseGroups/all");
        assertThrows(AbortException.class, mixed::validate);
        BytebaseBuilder plan = options("rollout");
        plan.setPlan("projects/other/plans/12");
        assertThrows(AbortException.class, plan::validate);
        FilePath workspace =
                new FilePath(Files.createTempDirectory("bytebase-links").toFile());
        var outside = Files.createTempDirectory("bytebase-outside");
        try {
            Files.createSymbolicLink(
                    java.nio.file.Path.of(workspace.child("escape").getRemote()), outside);
            assertThrows(AbortException.class, () -> WorkspaceFiles.child(workspace, "escape/secret.sql"));
        } finally {
            workspace.deleteRecursive();
            Files.delete(outside);
        }
    }
}
