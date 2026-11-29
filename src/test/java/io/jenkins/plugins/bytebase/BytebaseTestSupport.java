package io.jenkins.plugins.bytebase;

import static io.jenkins.plugins.bytebase.BytebaseClient.object;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import com.sun.net.httpserver.HttpServer;
import hudson.FilePath;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
import net.sf.json.JSONObject;
import org.jvnet.hudson.test.JenkinsRule;

final class BytebaseTestSupport {
    static final String PROJECT = "projects/example";
    static final String PLAN = PROJECT + "/plans/12";
    static final String ROLLOUT = PLAN + "/rollout";
    static final String STAGE = ROLLOUT + "/stages/test";
    static final String TARGET = "instances/example/databases/example";

    private BytebaseTestSupport() {}

    static void configure(JenkinsRule j, Api api) throws Exception {
        SystemCredentialsProvider.getInstance()
                .getCredentials()
                .add(new UsernamePasswordCredentialsImpl(
                        CredentialsScope.GLOBAL, "account", "test", "ci@example.com", "account-secret"));
        BytebaseGlobalConfiguration.get().setServers(List.of(new BytebaseServer("test", api.url(), "account")));
    }

    static BytebaseBuilder options(String command) {
        BytebaseBuilder value = new BytebaseBuilder("test", command, PROJECT);
        value.setFilePattern("migrations/**/*.sql");
        value.setTargets(TARGET);
        return value;
    }

    static void sql(FilePath workspace) throws Exception {
        workspace
                .child("migrations/V3__add_source_system.sql")
                .write("ALTER TABLE public.example ADD COLUMN source_system text;", "UTF-8");
    }

    static JSONObject stage(String environment, String status) {
        String name = ROLLOUT + "/stages/" + environment;
        return object(
                "name",
                name,
                "environment",
                "environments/" + environment,
                "tasks",
                List.of(object("name", name + "/tasks/1", "status", status)));
    }

    static final class Api implements AutoCloseable {
        private final HttpServer server;
        final List<JSONObject> requests = new CopyOnWriteArrayList<>();
        volatile BiFunction<String, JSONObject, JSONObject> handler = this::normal;
        volatile java.util.function.ToIntFunction<String> status = ignored -> 200;
        volatile String authorization;

        Api() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String method = exchange.getRequestURI().getPath().replaceAll(".*/", "");
                JSONObject body = JSONObject.fromObject(
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                requests.add(object(
                        "method",
                        method,
                        "body",
                        body,
                        "authorization",
                        String.valueOf(exchange.getRequestHeaders().getFirst("Authorization"))));
                authorization = exchange.getRequestHeaders().getFirst("Authorization");
                byte[] response = handler.apply(method, body).toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status.applyAsInt(method), response.length);
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        List<JSONObject> bodies(String method) {
            return requests.stream()
                    .filter(r -> r.getString("method").equals(method))
                    .map(r -> r.getJSONObject("body"))
                    .toList();
        }

        List<String> mutations() {
            return requests.stream()
                    .map(r -> r.getString("method"))
                    .filter(m -> m.startsWith("Create") || m.startsWith("Batch"))
                    .toList();
        }

        JSONObject normal(String method, JSONObject body) {
            return switch (method) {
                case "Login" -> object("token", "example-token");
                case "GetActuatorInfo" -> object("version", "3.22.1");
                case "CreateRelease" -> object("name", PROJECT + "/releases/example");
                case "CreatePlan", "GetPlan" -> object("name", PLAN);
                case "CreateRollout" -> object("name", ROLLOUT);
                case "GetRollout" -> object("name", ROLLOUT, "stages", List.of(stage("test", "DONE")));
                default -> object();
            };
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
