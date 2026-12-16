package dev.watdafawx.mcmcp.mcp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A minimal MCP server over streamable HTTP: JSON-RPC requests are POSTed to {@code /mcp} and
 * answered with a plain JSON body (no SSE stream; the spec allows that, and none of the tools
 * need server-initiated messages). Long-running tools such as {@code chat_wait} simply hold the
 * POST open until they finish.
 */
public final class McpServer {
    private static final Logger LOG = LoggerFactory.getLogger("mcmcp");
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeSpecialFloatingPointValues().create();
    private static final Set<String> KNOWN_VERSIONS = Set.of("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25");
    private static final String DEFAULT_VERSION = "2025-06-18";

    @FunctionalInterface
    public interface Handler {
        /** Returns anything Gson can serialize (Map, List, String, record...). */
        Object call(JsonObject args) throws Exception;
    }

    public record Tool(String name, String description, JsonObject inputSchema, boolean readOnly, Handler handler) {}
    public record Resource(String uri, String name, String description, String mimeType, Handler handler) {}
    public record PromptArgument(String name, String description, boolean required) {}
    public record Prompt(String name, String description, List<PromptArgument> arguments, Handler handler) {}

    private static final int MAX_REQUEST_BYTES = 1_048_576;
    private static final int MAX_REQUESTS_PER_MINUTE = 120;
    private static final ConcurrentHashMap<String, RequestWindow> RATE_LIMITS = new ConcurrentHashMap<>();
    private static final class RequestWindow {
        private long started = System.nanoTime();
        private int count;
        synchronized boolean allow() {
            long now = System.nanoTime();
            if (now - started >= TimeUnit.MINUTES.toNanos(1)) { started = now; count = 0; }
            return ++count <= MAX_REQUESTS_PER_MINUTE;
        }
    }

    /** Thrown by a handler for an expected failure; reported as a tool error, not logged. */
    public static final class ToolError extends RuntimeException {
        public ToolError(String message) { super(message); }
    }

    private final String name;
    private final String version;
    private final String instructions;
    private final Map<String, Tool> tools = new LinkedHashMap<>();
    private final Map<String, Resource> resources = new LinkedHashMap<>();
    private final Map<String, Prompt> prompts = new LinkedHashMap<>();
    /** Decides per call whether a tool is currently enabled (config can change at runtime). */
    private volatile Predicate<Tool> gate = t -> true;
    private HttpServer http;
    private ExecutorService pool;

    public McpServer(String name, String version, String instructions) {
        this.name = name;
        this.version = version;
        this.instructions = instructions;
    }

    public synchronized void add(Tool tool) {
        tools.put(tool.name(), tool);
    }

    public synchronized void addResource(Resource resource) { resources.put(resource.uri(), resource); }
    public synchronized void addPrompt(Prompt prompt) { prompts.put(prompt.name(), prompt); }

    public void setGate(Predicate<Tool> gate) {
        this.gate = gate;
    }

    /** Tools enabled right now. */
    public synchronized List<Tool> tools() {
        List<Tool> out = new ArrayList<>();
        for (Tool t : tools.values()) if (gate.test(t)) out.add(t);
        return out;
    }

    public boolean running() {
        return http != null;
    }

    public void start(String bind, int port, String token, Predicate<InetAddress> allowed) throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getByName(bind), port), 16);
        AtomicInteger n = new AtomicInteger();
        pool = new ThreadPoolExecutor(2, 8, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(64), r -> {
                    Thread t = new Thread(r, "mcmcp-http-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                }, new ThreadPoolExecutor.CallerRunsPolicy());
        http.setExecutor(pool);
        byte[] tokenBytes = token == null || token.isEmpty() ? null : token.getBytes(StandardCharsets.UTF_8);
        http.createContext("/", ex -> {
            try {
                handle(ex, tokenBytes, allowed);
            } catch (Throwable t) {
                LOG.warn("MCP request failed", t);
                try { send(ex, 500, "text/plain", "internal error"); } catch (IOException ignored) {}
            } finally {
                ex.close();
            }
        });
        http.start();
        LOG.info("MCP server listening on http://{}:{}/mcp{}", bind, port, tokenBytes != null ? " (bearer token required)" : "");
    }

    public void stop() {
        if (http != null) {
            http.stop(0);
            http = null;
        }
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
    }

    private void handle(HttpExchange ex, byte[] token, Predicate<InetAddress> allowed) throws IOException {
        InetAddress remote = ex.getRemoteAddress().getAddress();
        if (!allowed.test(remote)) {
            send(ex, 403, "text/plain", "forbidden");
            return;
        }
        // DNS-rebinding guard: a browser page on another site must not reach us.
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (origin != null && !origin.matches("https?://(localhost|127\\.0\\.0\\.1|\\[::1\\])(:\\d+)?/?")) {
            send(ex, 403, "text/plain", "origin not allowed");
            return;
        }
        if (token != null) {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            byte[] given = auth != null && auth.startsWith("Bearer ")
                    ? auth.substring(7).trim().getBytes(StandardCharsets.UTF_8) : new byte[0];
            if (!MessageDigest.isEqual(token, given)) {
                ex.getResponseHeaders().add("WWW-Authenticate", "Bearer");
                send(ex, 401, "text/plain", "unauthorized");
                return;
            }
        }
        String path = ex.getRequestURI().getPath();
        if (!allowRate(remote)) { send(ex, 429, "text/plain", "rate limit exceeded"); return; }
        switch (ex.getRequestMethod()) {
            case "POST" -> { if (!"/mcp".equals(path)) send(ex, 404, "text/plain", "not found"); else post(ex); }
            case "DELETE" -> { if (!"/mcp".equals(path)) send(ex, 404, "text/plain", "not found"); else send(ex, 200, "text/plain", ""); }
            case "GET" -> { if ("/health".equals(path)) send(ex, 200, "text/plain", "ok"); else send(ex, 405, "text/plain", "POST JSON-RPC to /mcp"); }
            default -> send(ex, 405, "text/plain", "method not allowed");
        }
    }

    private void post(HttpExchange ex) throws IOException {
        JsonElement body;
        try (InputStream in = ex.getRequestBody()) {
            byte[] bytes = in.readNBytes(MAX_REQUEST_BYTES + 1);
            if (bytes.length > MAX_REQUEST_BYTES) {
                send(ex, 413, "application/json", GSON.toJson(error(JsonNull.INSTANCE, -32600, "request too large")));
                return;
            }
            body = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
        } catch (Exception e) {
            send(ex, 400, "application/json", GSON.toJson(error(JsonNull.INSTANCE, -32700, "parse error")));
            return;
        }
        String[] session = {null};
        JsonElement out;
        if (body.isJsonArray()) {
            JsonArray replies = new JsonArray();
            for (JsonElement e : body.getAsJsonArray()) {
                JsonObject r = dispatch(e, session);
                if (r != null) replies.add(r);
            }
            out = replies.isEmpty() ? null : replies;
        } else {
            out = dispatch(body, session);
        }
        if (session[0] != null) ex.getResponseHeaders().add("Mcp-Session-Id", session[0]);
        if (out == null) {
            ex.sendResponseHeaders(202, -1);
            return;
        }
        send(ex, 200, "application/json", GSON.toJson(out));
    }

    private JsonObject dispatch(JsonElement e, String[] session) {
        if (!e.isJsonObject()) return error(JsonNull.INSTANCE, -32600, "invalid request");
        JsonObject req = e.getAsJsonObject();
        JsonElement id = req.get("id");
        String method = req.has("method") ? req.get("method").getAsString() : null;
        if (id == null || method == null) return null; // notification or a response to us: nothing to say
        JsonObject params = req.has("params") && req.get("params").isJsonObject() ? req.getAsJsonObject("params") : new JsonObject();
        try {
            return switch (method) {
                case "initialize" -> {
                    session[0] = UUID.randomUUID().toString();
                    String asked = params.has("protocolVersion") ? params.get("protocolVersion").getAsString() : DEFAULT_VERSION;
                    JsonObject r = new JsonObject();
                    r.addProperty("protocolVersion", KNOWN_VERSIONS.contains(asked) ? asked : DEFAULT_VERSION);
                    JsonObject caps = new JsonObject();
                    JsonObject toolCaps = new JsonObject();
                    toolCaps.addProperty("listChanged", false); // clients re-list on reconnect; disabled tools also refuse calls
                    caps.add("tools", toolCaps);
                    JsonObject resourceCaps = new JsonObject();
                    resourceCaps.addProperty("subscribe", false);
                    resourceCaps.addProperty("listChanged", false);
                    caps.add("resources", resourceCaps);
                    JsonObject promptCaps = new JsonObject();
                    promptCaps.addProperty("listChanged", false);
                    caps.add("prompts", promptCaps);
                    r.add("capabilities", caps);
                    JsonObject info = new JsonObject();
                    info.addProperty("name", name);
                    info.addProperty("version", version);
                    r.add("serverInfo", info);
                    r.addProperty("instructions", instructions);
                    yield result(id, r);
                }
                case "ping" -> result(id, new JsonObject());
                case "tools/list" -> {
                    JsonArray list = new JsonArray();
                    for (Tool t : tools()) {
                        JsonObject o = new JsonObject();
                        o.addProperty("name", t.name());
                        o.addProperty("description", t.description());
                        o.add("inputSchema", t.inputSchema());
                        JsonObject ann = new JsonObject();
                        ann.addProperty("readOnlyHint", t.readOnly());
                        o.add("annotations", ann);
                        list.add(o);
                    }
                    JsonObject r = new JsonObject();
                    r.add("tools", list);
                    yield result(id, r);
                }
                case "tools/call" -> result(id, callTool(params));
                case "resources/list" -> {
                    JsonArray list = new JsonArray();
                    synchronized (this) { for (Resource r : resources.values()) {
                        JsonObject item = new JsonObject();
                        item.addProperty("uri", r.uri()); item.addProperty("name", r.name());
                        item.addProperty("description", r.description()); item.addProperty("mimeType", r.mimeType());
                        list.add(item);
                    }}
                    yield result(id, single("resources", list));
                }
                case "resources/read" -> result(id, readResource(params));
                case "resources/templates/list" -> result(id, single("resourceTemplates", new JsonArray()));
                case "prompts/list" -> {
                    JsonArray list = new JsonArray();
                    synchronized (this) { for (Prompt p : prompts.values()) {
                        JsonObject item = new JsonObject(); item.addProperty("name", p.name()); item.addProperty("description", p.description());
                        JsonArray args = new JsonArray();
                        for (PromptArgument a : p.arguments()) {
                            JsonObject arg = new JsonObject(); arg.addProperty("name", a.name());
                            arg.addProperty("description", a.description()); arg.addProperty("required", a.required()); args.add(arg);
                        }
                        item.add("arguments", args); list.add(item);
                    }}
                    yield result(id, single("prompts", list));
                }
                case "prompts/get" -> result(id, getPrompt(params));
                default -> error(id, -32601, "method not found: " + method);
            };
        } catch (Exception ex) {
            return error(id, -32603, String.valueOf(ex.getMessage()));
        }
    }

    private JsonObject readResource(JsonObject params) throws Exception {
        String uri = params.has("uri") ? params.get("uri").getAsString() : "";
        Resource resource;
        synchronized (this) { resource = resources.get(uri); }
        if (resource == null) throw new IllegalArgumentException("unknown resource: " + uri);
        Object value = resource.handler().call(new JsonObject());
        JsonObject content = new JsonObject();
        content.addProperty("uri", uri); content.addProperty("mimeType", resource.mimeType());
        content.addProperty("text", value instanceof String s ? s : GSON.toJson(value));
        JsonArray contents = new JsonArray(); contents.add(content);
        return single("contents", contents);
    }

    private JsonObject getPrompt(JsonObject params) throws Exception {
        String name = params.has("name") ? params.get("name").getAsString() : "";
        Prompt prompt;
        synchronized (this) { prompt = prompts.get(name); }
        if (prompt == null) throw new IllegalArgumentException("unknown prompt: " + name);
        JsonObject args = params.has("arguments") && params.get("arguments").isJsonObject() ? params.getAsJsonObject("arguments") : new JsonObject();
        Object value = prompt.handler().call(args);
        JsonObject content = new JsonObject(); content.addProperty("type", "text");
        content.addProperty("text", value instanceof String s ? s : GSON.toJson(value));
        JsonObject message = new JsonObject(); message.addProperty("role", "user"); message.add("content", content);
        JsonArray messages = new JsonArray(); messages.add(message);
        JsonObject result = new JsonObject(); result.addProperty("description", prompt.description()); result.add("messages", messages);
        return result;
    }

    private static boolean allowRate(InetAddress remote) {
        String key = remote.getHostAddress();
        if (RATE_LIMITS.size() > 512) RATE_LIMITS.entrySet().removeIf(e -> System.nanoTime() - e.getValue().started > TimeUnit.MINUTES.toNanos(2));
        return RATE_LIMITS.computeIfAbsent(key, ignored -> new RequestWindow()).allow();
    }

    private JsonObject callTool(JsonObject params) {
        String toolName = params.has("name") ? params.get("name").getAsString() : "";
        JsonObject args = params.has("arguments") && params.get("arguments").isJsonObject() ? params.getAsJsonObject("arguments") : new JsonObject();
        Tool tool;
        synchronized (this) { tool = tools.get(toolName); }
        if (tool == null) return toolResult("unknown tool: " + toolName, true);
        if (!gate.test(tool)) return toolResult(toolName + " is disabled in config/mcmcp-common.toml ([features] actions / actionsCommands); the change applies without a restart", true);
        try {
            Object value = tool.handler().call(args);
            String text = value instanceof String s ? s : GSON.toJson(value);
            return toolResult(text, false);
        } catch (ToolError err) {
            return toolResult(err.getMessage(), true);
        } catch (Throwable t) {
            LOG.warn("Tool {} failed", toolName, t);
            return toolResult(t.getClass().getSimpleName() + ": " + t.getMessage(), true);
        }
    }

    private static JsonObject toolResult(String text, boolean isError) {
        JsonObject c = new JsonObject();
        c.addProperty("type", "text");
        c.addProperty("text", text);
        JsonArray content = new JsonArray();
        content.add(c);
        JsonObject r = new JsonObject();
        r.add("content", content);
        r.addProperty("isError", isError);
        return r;
    }

    private static JsonObject single(String key, JsonElement value) {
        JsonObject o = new JsonObject();
        o.add(key, value);
        return o;
    }

    private static JsonObject result(JsonElement id, JsonObject result) {
        JsonObject o = new JsonObject();
        o.addProperty("jsonrpc", "2.0");
        o.add("id", id);
        o.add("result", result);
        return o;
    }

    private static JsonObject error(JsonElement id, int code, String message) {
        JsonObject err = new JsonObject();
        err.addProperty("code", code);
        err.addProperty("message", message);
        JsonObject o = new JsonObject();
        o.addProperty("jsonrpc", "2.0");
        o.add("id", id);
        o.add("error", err);
        return o;
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        }
    }
}
