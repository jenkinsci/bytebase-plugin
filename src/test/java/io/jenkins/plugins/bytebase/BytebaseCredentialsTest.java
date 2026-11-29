package io.jenkins.plugins.bytebase;

import static io.jenkins.plugins.bytebase.BytebaseClient.object;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.Api;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.PROJECT;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.TARGET;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.configure;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.options;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.sql;
import static org.junit.jupiter.api.Assertions.*;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.domains.Domain;
import com.cloudbees.plugins.credentials.domains.HostnameSpecification;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.Result;
import hudson.model.User;
import hudson.security.ACL;
import hudson.util.Secret;
import java.util.List;
import java.util.Set;
import jenkins.model.Jenkins;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class BytebaseCredentialsTest {
    @Test
    void missingCredentialsDoNotCallBytebase(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            BytebaseGlobalConfiguration.get().setServers(List.of(new BytebaseServer("test", api.url(), "missing")));
            FreeStyleProject job = j.createFreeStyleProject();
            job.getBuildersList().add(options("check"));
            FreeStyleBuild build = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            j.assertLogContains("credential is missing or unavailable", build);
            assertTrue(api.requests.isEmpty());
            configure(j, api);
            BytebaseGlobalConfiguration.get().setServers(List.of(new BytebaseServer("test", api.url(), "")));
            BytebaseBuilder override = options("check");
            override.setCredentialsId("account");
            job.getBuildersList().clear();
            job.getBuildersList().add(override);
            sql(j.jenkins.getWorkspaceFor(job));
            j.buildAndAssertSuccess(job);
            assertEquals(1, api.bodies("Login").size());
        }
    }

    @Test
    void namedConnectionsUseDistinctAccountsAndNeverFallback(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            var credentials = SystemCredentialsProvider.getInstance().getCredentials();
            credentials.add(
                    new UsernamePasswordCredentialsImpl(CredentialsScope.GLOBAL, "a", "", "a@example.com", "key-a"));
            credentials.add(
                    new UsernamePasswordCredentialsImpl(CredentialsScope.GLOBAL, "b", "", "b@example.com", "key-b"));
            BytebaseGlobalConfiguration.get()
                    .setServers(List.of(
                            new BytebaseServer("shared", api.url(), "a"),
                            new BytebaseServer("team-b", api.url(), "b")));
            api.handler = (method, body) -> method.equals("Login")
                    ? object("token", body.getString("email").equals("a@example.com") ? "token-a" : "token-b")
                    : api.normal(method, body);
            WorkflowJob pipeline = j.createProject(WorkflowJob.class);
            pipeline.setDefinition(new CpsFlowDefinition("""
                    node {
                      writeFile file: 'V1.sql', text: 'CREATE TABLE public.example(id int);'
                      bytebase serverName: 'shared', command: 'check', project: 'projects/example',
                        targets: 'instances/example/databases/example', filePattern: '*.sql'
                      bytebase serverName: 'team-b', command: 'check', project: 'projects/example',
                        targets: 'instances/example/databases/example', filePattern: '*.sql'
                    }
                    """, true));
            j.buildAndAssertSuccess(pipeline);
            assertEquals(
                    List.of("Bearer token-a", "Bearer token-b"),
                    api.requests.stream()
                            .filter(r -> r.getString("method").equals("CheckRelease"))
                            .map(r -> r.getString("authorization"))
                            .toList());
            FreeStyleProject job = j.createFreeStyleProject();
            BytebaseBuilder step = new BytebaseBuilder("team-b", "rollout", PROJECT);
            step.setTargets(TARGET);
            step.setFilePattern("migrations/*.sql");
            job.getBuildersList().add(step);
            sql(j.jenkins.getWorkspaceFor(job));
            api.requests.clear();
            api.status = method -> method.equals("Login") ? 401 : 200;
            FreeStyleBuild badKey = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            j.assertLogContains("Service Key", badKey);
            assertEquals(1, api.bodies("Login").size());
            assertEquals("b@example.com", api.bodies("Login").get(0).getString("email"));
            assertTrue(api.mutations().isEmpty());
            api.requests.clear();
            step.setCredentialsId("missing-override");
            j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            assertTrue(api.requests.isEmpty());
            step.setCredentialsId("");
            step = new BytebaseBuilder("team-b", "check", PROJECT);
            step.setTargets(TARGET);
            step.setFilePattern("migrations/*.sql");
            job.getBuildersList().clear();
            job.getBuildersList().add(step);
            api.status = method -> method.equals("CheckRelease") ? 403 : 200;
            FreeStyleBuild denied = j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            j.assertLogContains("No fallback credential", denied);
            assertEquals(1, api.bodies("Login").size());
            assertTrue(api.mutations().isEmpty());
            api.requests.clear();
            step.setExpectedUrl("https://wrong.invalid");
            j.assertBuildStatus(Result.FAILURE, job.scheduleBuild2(0));
            assertTrue(api.requests.isEmpty());
        }
    }

    @Test
    void credentialOverrideDropdownHonorsJobPermissionsAndConnectionDomain(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            SystemCredentialsProvider.getInstance()
                    .getCredentials()
                    .add(new StringCredentialsImpl(
                            CredentialsScope.GLOBAL, "access-token", "", Secret.fromString("token-secret")));
            CredentialsProvider.lookupStores(j.jenkins)
                    .iterator()
                    .next()
                    .addDomain(
                            new Domain("other", "", List.of(new HostnameSpecification("other.invalid", null))),
                            List.of(new UsernamePasswordCredentialsImpl(
                                    CredentialsScope.GLOBAL,
                                    "other-account",
                                    "",
                                    "other@example.com",
                                    "other-secret")));
            FreeStyleProject job = j.createFreeStyleProject();
            BytebaseBuilder step = options("check");
            step.setCredentialsId("account");
            job.getBuildersList().add(step);
            job = j.configRoundtrip(job);
            assertEquals(
                    "account", job.getBuildersList().get(BytebaseBuilder.class).getCredentialsId());
            var descriptor = j.jenkins.getDescriptorByType(BytebaseBuilder.DescriptorImpl.class);
            assertEquals(
                    Set.of("", "account", "access-token", "removed-account"),
                    descriptor.doFillCredentialsIdItems(job, "test", "removed-account").stream()
                            .map(option -> option.value)
                            .collect(java.util.stream.Collectors.toSet()));
            assertEquals(
                    List.of("", "removed-account"),
                    descriptor.doFillCredentialsIdItems(job, "unknown", "removed-account").stream()
                            .map(option -> option.value)
                            .toList());
            var web = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
            var endpoint = job.getUrl()
                    + "descriptorByName/io.jenkins.plugins.bytebase.BytebaseBuilder/fillCredentialsIdItems?serverName=test";
            assertTrue(List.of(404, 405)
                    .contains(web.goTo(endpoint, null).getWebResponse().getStatusCode()));
            var post = web.loadWebResponse(web.addCrumb(
                    new WebRequest(j.getURL().toURI().resolve(endpoint).toURL(), HttpMethod.POST)));
            assertEquals(200, post.getStatusCode());
            assertTrue(post.getContentAsString().contains("access-token"));
            assertFalse(post.getContentAsString().contains("other-account"));
            assertFalse(post.getContentAsString().contains("account-secret"));
            assertFalse(post.getContentAsString().contains("token-secret"));
            j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
            j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                    .grant(Jenkins.READ, Item.READ)
                    .everywhere()
                    .to("reader", "editor")
                    .grant(Item.CONFIGURE)
                    .onItems(job)
                    .to("editor"));
            try (var ignored = ACL.as2(User.getById("reader", true).impersonate2())) {
                assertTrue(descriptor.doFillCredentialsIdItems(job, "test", "").stream()
                        .allMatch(option -> option.value.isEmpty()));
                assertTrue(descriptor.doFillCredentialsIdItems(null, "test", "").stream()
                        .allMatch(option -> option.value.isEmpty()));
                assertEquals(
                        List.of("saved-id"),
                        descriptor.doFillCredentialsIdItems(job, "test", "saved-id").stream()
                                .map(option -> option.value)
                                .toList());
            }
            try (var ignored = ACL.as2(User.getById("editor", true).impersonate2())) {
                assertTrue(descriptor.doFillCredentialsIdItems(job, "test", "").stream()
                        .anyMatch(option -> option.value.equals("account")));
                assertTrue(descriptor.doFillCredentialsIdItems(null, "test", "").stream()
                        .allMatch(option -> option.value.isEmpty()));
            }
            assertTrue(api.requests.isEmpty(), "Rendering credentials must not call Bytebase");
        }
    }
}
