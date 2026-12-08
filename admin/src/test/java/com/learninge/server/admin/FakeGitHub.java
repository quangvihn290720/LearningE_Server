package com.learninge.server.admin;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import tools.jackson.databind.json.JsonMapper;

/**
 * GitHub giả trong bộ nhớ: đủ các lời gọi {@link GitHubClient} dùng, kiểm cả luật fast-forward của ref.
 */
final class FakeGitHub implements AutoCloseable {
    static final String REPO = "team/LearningE_Server";
    private static final JsonMapper JSON = JsonMapper.shared();

    record Commit(String tree, String parent, String message) {
    }

    final Map<String, Map<String, String>> trees = new HashMap<>();
    final Map<String, Commit> commits = new HashMap<>();
    final Map<String, String> branches = new HashMap<>();
    final Map<String, String> blobs = new HashMap<>();
    final List<Map<String, Object>> pulls = new ArrayList<>();
    /**
     * Kết quả CI theo commit: thiếu là CI chưa chạy.
     */
    final Map<String, List<Map<String, String>>> checkRuns = new HashMap<>();
    final List<String> requests = new ArrayList<>();
    private final AtomicInteger ids = new AtomicInteger();
    private final HttpServer server;

    FakeGitHub(Map<String, String> mainFiles) throws IOException {
        String tree = tree(mainFiles);
        String commit = id("c");
        commits.put(commit, new Commit(tree, null, "init"));
        branches.put("main", commit);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/repos/" + REPO + "/", this::handle);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    Map<String, String> filesAt(String branch) {
        return trees.get(commits.get(branches.get(branch)).tree());
    }

    private String id(String prefix) {
        return prefix + ids.incrementAndGet();
    }

    private String tree(Map<String, String> files) {
        String id = id("t");
        trees.put(id, new LinkedHashMap<>(files));
        return id;
    }

    @SuppressWarnings("unchecked")
    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath().substring(("/repos/" + REPO).length());
        String query = exchange.getRequestURI().getRawQuery();
        String method = exchange.getRequestMethod();
        requests.add(method + " " + path);
        if (!"Bearer test-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            reply(exchange, 401, Map.of("message", "Bad credentials"));
            return;
        }
        byte[] raw = exchange.getRequestBody().readAllBytes();
        Map<String, Object> body = raw.length == 0 ? Map.of() : JSON.readValue(raw, Map.class);
        synchronized (this) {
            if (method.equals("GET") && path.startsWith("/git/ref/heads/")) {
                String head = branches.get(path.substring("/git/ref/heads/".length()));
                if (head == null) {
                    reply(exchange, 404, Map.of("message", "Not Found"));
                } else {
                    reply(exchange, 200, Map.of("object", Map.of("sha", head)));
                }
            } else if (method.equals("GET") && path.startsWith("/git/commits/")) {
                String sha = path.substring("/git/commits/".length());
                reply(exchange, 200, Map.of("sha", sha, "tree", Map.of("sha", commits.get(sha).tree())));
            } else if (method.equals("GET") && path.startsWith("/git/trees/")) {
                List<Map<String, String>> entries = new ArrayList<>();
                trees.get(path.substring("/git/trees/".length())).forEach(
                        (file, content) -> {
                            String blob = "b" + Integer.toHexString(content.hashCode());
                            blobs.put(blob, content);
                            entries.add(Map.of("path", file, "type", "blob", "sha", blob));
                        });
                reply(exchange, 200, Map.of("tree", entries, "truncated", false));
            } else if (method.equals("GET") && path.startsWith("/git/blobs/")) {
                String content = blobs.get(path.substring("/git/blobs/".length()));
                String encoded = Base64.getMimeEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8));
                reply(exchange, 200, Map.of("content", encoded, "encoding", "base64"));
            } else if (method.equals("POST") && path.equals("/git/trees")) {
                Map<String, String> files = new LinkedHashMap<>(trees.get((String) body.get("base_tree")));
                for (Map<String, String> entry : (List<Map<String, String>>) body.get("tree")) {
                    files.put(entry.get("path"), entry.get("content"));
                }
                reply(exchange, 201, Map.of("sha", tree(files)));
            } else if (method.equals("POST") && path.equals("/git/commits")) {
                String sha = id("c");
                List<String> parents = (List<String>) body.get("parents");
                commits.put(sha, new Commit((String) body.get("tree"), parents.getFirst(), (String) body.get("message")));
                reply(exchange, 201, Map.of("sha", sha));
            } else if (method.equals("PATCH") && path.startsWith("/git/refs/heads/")) {
                String branch = path.substring("/git/refs/heads/".length());
                String sha = (String) body.get("sha");
                String head = branches.get(branch);
                if (head == null) {
                    reply(exchange, 422, Map.of("message", "Reference does not exist"));
                } else if (!Boolean.TRUE.equals(body.get("force")) && !head.equals(commits.get(sha).parent())) {
                    reply(exchange, 422, Map.of("message", "Update is not a fast forward"));
                } else {
                    branches.put(branch, sha);
                    reply(exchange, 200, Map.of("object", Map.of("sha", sha)));
                }
            } else if (method.equals("POST") && path.equals("/git/refs")) {
                branches.put(((String) body.get("ref")).substring("refs/heads/".length()), (String) body.get("sha"));
                reply(exchange, 201, Map.of("ref", body.get("ref")));
            } else if (method.equals("GET") && path.equals("/pulls")) {
                String head = java.net.URLDecoder.decode(query.replaceAll(".*head=([^&]*).*", "$1"),
                        StandardCharsets.UTF_8);
                String state = query.replaceAll(".*state=([a-z]+).*", "$1");
                reply(exchange, 200, pulls.stream().filter(p -> head.equals("team:" + p.get("head")))
                        .filter(p -> state.equals(p.get("state"))).map(this::pullJson).toList());
            } else if (method.equals("GET") && path.matches("/pulls/[0-9]+/commits")) {
                Map<String, Object> pull = pulls.get(Integer.parseInt(path.split("/")[2]) - 1);
                List<Map<String, Object>> list = new ArrayList<>();
                for (String c = branches.get((String) pull.get("head")); c != null && !isAncestor(c,
                        branches.get("main")); c = commits.get(c).parent()) {
                    list.addFirst(Map.of("sha", c, "commit", Map.of("message", commits.get(c).message())));
                }
                reply(exchange, 200, list);
            } else if (method.equals("GET") && path.matches("/pulls/[0-9]+")) {
                reply(exchange, 200, pullJson(pulls.get(Integer.parseInt(path.substring(7)) - 1)));
            } else if (method.equals("GET") && path.matches("/commits/[^/]+/check-runs")) {
                List<Map<String, String>> runs = checkRuns.getOrDefault(path.split("/")[2], List.of());
                reply(exchange, 200, Map.of("total_count", runs.size(), "check_runs", runs));
            } else if (method.equals("PUT") && path.matches("/pulls/[0-9]+/merge")) {
                Map<String, Object> pull = pulls.get(Integer.parseInt(path.split("/")[2]) - 1);
                String head = branches.get((String) pull.get("head"));
                if (!head.equals(body.get("sha"))) {
                    reply(exchange, 409, Map.of("message", "Head branch was modified"));
                } else {
                    String merged = id("c");
                    Commit tip = commits.get(head);
                    commits.put(merged, new Commit(tip.tree(), branches.get("main"), (String) body.get("commit_title")));
                    branches.put("main", merged);
                    pull.put("state", "closed");
                    pull.put("merged_at", "2026-12-02T00:00:00Z");
                    pull.put("merge_commit_sha", merged);
                    reply(exchange, 200, Map.of("merged", true, "sha", merged, "message", "merged"));
                }
            } else if (method.equals("DELETE") && path.startsWith("/git/refs/heads/")) {
                branches.remove(path.substring("/git/refs/heads/".length()));
                reply(exchange, 204, Map.of());
            } else if (method.equals("GET") && path.startsWith("/compare/")) {
                String[] range = path.substring("/compare/".length()).split("[.]{3}");
                reply(exchange, 200, Map.of("status", range[0].equals(range[1]) ? "identical"
                        : isAncestor(range[0], range[1]) ? "ahead" : "behind"));
            } else if (method.equals("POST") && path.equals("/pulls")) {
                int number = pulls.size() + 1;
                Map<String, Object> pull = new HashMap<>(Map.of("number", number, "head", body.get("head"),
                        "html_url", "https://github.com/" + REPO + "/pull/" + number, "state", "open"));
                pulls.add(pull);
                reply(exchange, 201, pullJson(pull));
            } else {
                reply(exchange, 404, Map.of("message", "Not Found: " + method + " " + path));
            }
        }
    }

    private Map<String, Object> pullJson(Map<String, Object> pull) {
        Map<String, Object> json = new HashMap<>(pull);
        String head = branches.getOrDefault((String) pull.get("head"), "gone");
        json.put("head", Map.of("sha", head));
        json.put("mergeable", true);
        return json;
    }

    private boolean isAncestor(String ancestor, String commit) {
        for (String c = commit; c != null; c = commits.get(c).parent()) {
            if (c.equals(ancestor)) {
                return true;
            }
        }
        return false;
    }

    private static void reply(HttpExchange exchange, int status, Object body) {
        try {
            byte[] bytes = JSON.writeValueAsBytes(body);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, status == 204 ? -1 : bytes.length);
            if (status != 204) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
