package io.jenkins.plugins.bytebase;

import static io.jenkins.plugins.bytebase.BytebaseTestSupport.Api;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.PLAN;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.PROJECT;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.TARGET;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.configure;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.options;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.sql;
import static org.junit.jupiter.api.Assertions.*;

import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.User;
import hudson.security.ACL;
import hudson.util.FormValidation;
import java.nio.file.Files;
import java.util.List;
import jenkins.model.Jenkins;
import org.htmlunit.html.HtmlInput;
import org.htmlunit.html.HtmlSelect;
import org.htmlunit.html.HtmlTextArea;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class BytebaseConfigurationTest {
    @Test
    void snippetGeneratorUsesAdvancedDefaultsWithoutOpeningSection(JenkinsRule j) throws Exception {
        try (Api api = new Api();
                var web = j.createWebClient()) {
            configure(j, api);
            WorkflowJob job = j.createProject(WorkflowJob.class);
            var page = web.getPage(job, "pipeline-syntax/");
            HtmlSelect steps = page.getFirstByXPath("//select[contains(@class, 'dropdownList')]");
            steps.setSelectedAttribute(
                    steps.getOptions().stream()
                            .filter(option -> option.getText().startsWith("bytebase:"))
                            .findFirst()
                            .orElseThrow(),
                    true);
            web.waitForBackgroundJavaScript(5000);

            HtmlInput timeout = page.getFirstByXPath("//input[@name='_.httpTimeoutSeconds']");
            HtmlInput wait = page.getFirstByXPath("//input[@name='_.waitTimeoutSeconds']");
            HtmlInput poll = page.getFirstByXPath("//input[@name='_.pollIntervalSeconds']");
            HtmlSelect timezone = page.getFirstByXPath("//select[@name='_.releaseIdTimezone']");
            assertEquals("120", timeout.getValue());
            assertEquals("3600", wait.getValue());
            assertEquals("5", poll.getValue());
            assertEquals("UTC", timezone.getSelectedOptions().getFirst().getValueAttribute());
            page.<HtmlInput>getFirstByXPath("//input[@name='_.project']").setValue(PROJECT);
            page.<HtmlInput>getFirstByXPath("//input[@name='_.filePattern']").setValue("migrations/**/*.sql");
            page.<HtmlTextArea>getFirstByXPath("//textarea[@name='_.targets']").setText(TARGET);
            page.getHtmlElementById("generatePipelineScript").click();
            web.waitForBackgroundJavaScript(5000);
            String snippet =
                    page.<HtmlTextArea>getHtmlElementById("prototypeText").getText();
            assertTrue(snippet.startsWith("bytebase "), snippet);
            assertFalse(snippet.contains("TimeoutSeconds: 0"), snippet);
            assertFalse(snippet.contains("pollIntervalSeconds: 0"), snippet);
            job.setDefinition(new CpsFlowDefinition("""
                    node {
                      writeFile file: 'migrations/V1__example.sql', text: 'SELECT 1;'
                    """ + snippet + "\n}", true));
            j.buildAndAssertSuccess(job);
            assertEquals(1, api.bodies("CheckRelease").size());
        }
    }

    @Test
    void freestyleAndConfigurationRoundtrip(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            FreeStyleProject job = j.createFreeStyleProject();
            BytebaseBuilder options = options("check");
            options.setCustomRules("All tables need a primary key");
            options.setReleaseIdTimezone("+07:00");
            job.getBuildersList().add(options);
            job = j.configRoundtrip(job);
            assertEquals(
                    "All tables need a primary key",
                    job.getBuildersList().get(BytebaseBuilder.class).getCustomRules());
            assertEquals(
                    "+07:00", job.getBuildersList().get(BytebaseBuilder.class).getReleaseIdTimezone());
            sql(j.jenkins.getWorkspaceFor(job));
            FreeStyleBuild build = j.buildAndAssertSuccess(job);
            assertTrue(j.jenkins
                    .getWorkspaceFor(job)
                    .child("bytebase-result.json")
                    .readToString()
                    .contains("checkResults"));
            assertEquals(
                    "All tables need a primary key",
                    api.bodies("CheckRelease").get(0).getString("customRules"));
            assertEquals(
                    200,
                    j.createWebClient()
                            .getPage(build, "bytebase/")
                            .getWebResponse()
                            .getStatusCode());
            var configurationPage = j.createWebClient().goTo("configure");
            assertTrue(configurationPage.asNormalizedText().contains("Bytebase"));
            j.submit(configurationPage.getFormByName("config"));
            BytebaseGlobalConfiguration.get().load();
            assertEquals(
                    "test",
                    BytebaseGlobalConfiguration.get().getServers().get(0).getName());
            assertEquals(
                    api.url(),
                    BytebaseGlobalConfiguration.get().getServers().get(0).getUrl());
            assertEquals(
                    "account",
                    BytebaseGlobalConfiguration.get().getServers().get(0).getCredentialsId());
        }
    }

    @Test
    void formValidationFollowsCommandRequirements(JenkinsRule j) {
        var descriptor = j.jenkins.getDescriptorByType(BytebaseBuilder.DescriptorImpl.class);
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckProject("example").kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckProject(PROJECT).kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckTargets(TARGET, "inspect", PROJECT, "").kind);
        assertEquals(
                FormValidation.Kind.ERROR,
                descriptor.doCheckTargets(TARGET + ",instances/other/databases/other", "inspect", PROJECT, "").kind);
        String group = PROJECT + "/databaseGroups/all";
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckTargets(group, "check", PROJECT, "").kind);
        assertEquals(
                FormValidation.Kind.ERROR, descriptor.doCheckTargets(group + "," + TARGET, "check", PROJECT, "").kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckTargets("", "rollout", PROJECT, PLAN).kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckTargetStage("", "rollout").kind);
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckTargetStage("", "inspect").kind);
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckTargetStage("test", "rollout").kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckTargetStage("environments/test", "inspect").kind);
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckFilePattern("", "check", "").kind);
        assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckFilePattern("../example.sql", "rollout", "").kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckFilePattern("migrations/**/*.sql", "check", "").kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckFilePattern("", "inspect", "").kind);
        assertEquals(FormValidation.Kind.OK, descriptor.doCheckFilePattern("", "rollout", PLAN).kind);
    }

    @Test
    void formEndpointsRequireOverallRead(JenkinsRule j) {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(
                new MockAuthorizationStrategy().grant(Jenkins.READ).everywhere().to("reader"));
        var descriptor = j.jenkins.getDescriptorByType(BytebaseBuilder.DescriptorImpl.class);
        try (var ignored = ACL.as2(User.getById("restricted", true).impersonate2())) {
            assertTrue(descriptor.doFillInspectionModeItems().isEmpty());
            assertTrue(descriptor.doFillReleaseIdTimezoneItems("+07:00").isEmpty());
            assertEquals(FormValidation.Kind.OK, descriptor.doCheckProject("invalid").kind);
            assertEquals(FormValidation.Kind.OK, descriptor.doCheckTargets("", "check", PROJECT, "").kind);
            assertEquals(FormValidation.Kind.OK, descriptor.doCheckTargetStage("", "inspect").kind);
            assertEquals(FormValidation.Kind.OK, descriptor.doCheckFilePattern("", "check", "").kind);
        }
        try (var ignored = ACL.as2(User.getById("reader", true).impersonate2())) {
            assertEquals(
                    List.of("preflight", "ready", "done"),
                    descriptor.doFillInspectionModeItems().stream()
                            .map(option -> option.value)
                            .toList());
            assertTrue(descriptor.doFillReleaseIdTimezoneItems("+07:00").stream()
                    .anyMatch(option -> option.value.equals("+07:00")));
            assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckProject("invalid").kind);
            assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckTargets("", "check", PROJECT, "").kind);
            assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckTargetStage("", "inspect").kind);
            assertEquals(FormValidation.Kind.ERROR, descriptor.doCheckFilePattern("", "check", "").kind);
        }
    }

    @Test
    void jobsSavedBeforeInspectionFieldsRemainExecutable(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            FreeStyleProject job = j.createFreeStyleProject();
            job.getBuildersList().add(options("check"));
            job.save();
            var configFile = job.getConfigFile().getFile().toPath();
            String xml = Files.readString(configFile);
            for (String field :
                    List.of("inspectionMode", "expectedUrl", "expectedHost", "expectedPort", "expectedService")) {
                xml = xml.replaceAll("(?s)<" + field + "(?:\\s[^>]*)?/>|<" + field + ">.*?</" + field + ">", "");
            }
            Files.writeString(configFile, xml);
            job.doReload();
            BytebaseBuilder restored = job.getBuildersList().get(BytebaseBuilder.class);
            assertEquals("preflight", restored.getInspectionMode());
            assertEquals("", restored.getExpectedUrl());
            assertEquals("", restored.getExpectedHost());
            assertEquals("", restored.getExpectedPort());
            assertEquals("", restored.getExpectedService());
            assertEquals("migrations/**/*.sql", restored.getFilePattern());
            sql(j.jenkins.getWorkspaceFor(job));
            j.buildAndAssertSuccess(job);
            assertEquals(1, api.bodies("CheckRelease").size());
            assertTrue(api.mutations().isEmpty());
        }
    }
}
