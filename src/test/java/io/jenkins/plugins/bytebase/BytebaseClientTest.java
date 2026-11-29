package io.jenkins.plugins.bytebase;

import static io.jenkins.plugins.bytebase.BytebaseClient.object;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.Api;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.PLAN;
import static io.jenkins.plugins.bytebase.BytebaseTestSupport.configure;
import static org.junit.jupiter.api.Assertions.*;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.sun.net.httpserver.HttpServer;
import hudson.ProxyConfiguration;
import hudson.util.Secret;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class BytebaseClientTest {
    @Test
    void accessTokensAndAuthRefreshRespectRetryBoundaries(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            var store = SystemCredentialsProvider.getInstance().getCredentials();
            store.add(new StringCredentialsImpl(
                    CredentialsScope.GLOBAL, "token", "", Secret.fromString("example-token")));
            BytebaseServer server = new BytebaseServer("token", api.url(), "token");
            BytebaseClient client = BytebaseClient.forServer(server, null, "", 10);
            client.login();
            client.call("ReleaseService", "CheckRelease", object());
            assertTrue(api.bodies("Login").isEmpty());
            assertEquals("Bearer example-token", api.authorization);
            AtomicInteger calls = new AtomicInteger();
            api.status = method -> method.equals("GetPlan") && calls.getAndIncrement() == 0 ? 401 : 200;
            client = BytebaseClient.forServer(new BytebaseServer("test", api.url(), "account"), null, "", 10);
            client.login();
            client.call("PlanService", "GetPlan", object("name", PLAN));
            assertEquals(2, api.bodies("Login").size());
            api.status = method -> method.equals("CreateRelease") ? 503 : 200;
            BytebaseClient mutationClient = client;
            assertThrows(IOException.class, () -> mutationClient.call("ReleaseService", "CreateRelease", object()));
            assertEquals(1, api.bodies("CreateRelease").size());
        }
    }

    @Test
    void connectionTestExplainsMissingAndInvalidServiceKeys(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            var web = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
            for (String path : List.of(
                    "descriptorByName/io.jenkins.plugins.bytebase.BytebaseServer/fillCredentialsIdItems?url="
                            + java.net.URLEncoder.encode(api.url(), StandardCharsets.UTF_8),
                    "descriptorByName/io.jenkins.plugins.bytebase.BytebaseBuilder/fillServerNameItems")) {
                var endpoint = j.getURL().toURI().resolve(path).toURL();
                var get = web.getPage(endpoint.toString()).getWebResponse();
                assertTrue(List.of(404, 405).contains(get.getStatusCode()), "Dropdown must reject GET");
                var post = web.loadWebResponse(web.addCrumb(new WebRequest(endpoint, HttpMethod.POST)));
                assertEquals(200, post.getStatusCode());
                assertTrue(post.getContentAsString().contains(path.contains("CredentialsId") ? "account" : "test"));
                assertFalse(post.getContentAsString().contains("account-secret"));
            }
            assertTrue(api.requests.isEmpty(), "Listing credentials and connections must not call Bytebase");
            var descriptor = new BytebaseServer.DescriptorImpl();
            assertEquals(
                    hudson.util.FormValidation.Kind.ERROR, descriptor.doTestConnection("test", api.url(), "").kind);
            assertEquals(
                    hudson.util.FormValidation.Kind.OK, descriptor.doTestConnection("test", api.url(), "account").kind);
            api.status = method -> method.equals("Login") ? 401 : 200;
            var failed = descriptor.doTestConnection("test", api.url(), "account");
            assertEquals(hudson.util.FormValidation.Kind.ERROR, failed.kind);
            assertTrue(failed.getMessage().contains("Service Key"));
            assertTrue(api.mutations().isEmpty());
        }
    }

    @Test
    void httpClientHonorsControllerNetworkSettingsWithoutFollowingRedirects(JenkinsRule j) throws Exception {
        try (Api api = new Api()) {
            configure(j, api);
            List<String> proxiedPaths = new CopyOnWriteArrayList<>();
            List<String> authorizations = new CopyOnWriteArrayList<>();
            AtomicInteger status = new AtomicInteger(200);
            HttpServer proxy = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            proxy.createContext("/", exchange -> {
                proxiedPaths.add(exchange.getRequestURI().toString());
                authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
                exchange.getRequestBody().readAllBytes();
                byte[] response = object("token", "proxy-token").toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Location", api.url() + "/redirect-target");
                exchange.sendResponseHeaders(status.get(), response.length);
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            proxy.start();
            ProxyConfiguration original = j.jenkins.proxy;
            try {
                j.jenkins.proxy =
                        new ProxyConfiguration("127.0.0.1", proxy.getAddress().getPort());
                BytebaseServer server = new BytebaseServer("proxied", "http://bytebase.invalid", "account");
                BytebaseClient client = BytebaseClient.forServer(server, null, "", 5);
                client.login();
                client.call("ReleaseService", "CheckRelease", object());
                assertEquals(
                        List.of(
                                "http://bytebase.invalid/bytebase.v1.AuthService/Login",
                                "http://bytebase.invalid/bytebase.v1.ReleaseService/CheckRelease"),
                        proxiedPaths);
                assertEquals(List.of("null", "Bearer proxy-token"), authorizations);
                assertTrue(api.requests.isEmpty());
                j.jenkins.proxy.setNoProxyHost("127.0.0.1");
                BytebaseClient direct = BytebaseClient.forServer(
                        BytebaseGlobalConfiguration.get().findServer("test"), null, "", 5);
                direct.login();
                direct.call("ReleaseService", "CheckRelease", object());
                assertEquals(2, proxiedPaths.size(), "Excluded hosts must bypass the controller proxy");
                assertEquals(1, api.bodies("CheckRelease").size());
                api.requests.clear();
                status.set(307);
                IOException redirect =
                        assertThrows(IOException.class, () -> client.call("ReleaseService", "CheckRelease", object()));
                assertTrue(redirect.getMessage().contains("HTTP 307"));
                assertEquals(3, proxiedPaths.size());
                assertTrue(api.requests.isEmpty(), "Redirects must not forward the access token to another host");
            } finally {
                j.jenkins.proxy = original;
                proxy.stop(0);
            }
        }
    }
}
