package com.learninge.server.admin;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phần nhỏ của GitHub REST API mà trang admin cần: đọc một thư mục ở một commit, ghi một commit lên nhánh, mở PR.
 */
public class GitHubClient {
    private static final JsonMapper JSON =
            JsonMapper.builder()
                    .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                    .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .build();
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final String api;
    private final String repo;
    private final String token;
    /**
     * Blob không đổi theo mã băm nên giữ mãi được.
     */
    private final Map<String, String> blobs = new ConcurrentHashMap<>();

    public GitHubClient(String api, String repo, String token) {
        this.api = api.replaceAll("/+$", "");
        this.repo = repo;
        this.token = token;
    }

    /**
     * GitHub trả lỗi; {@code status} 0 là không gọi được.
     */
    public static final class GitHubException extends RuntimeException {
        private final int status;

        GitHubException(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    record Ref(RefObject object) {
    }

    record RefObject(String sha) {
    }

    record Commit(String sha, TreeRef tree) {
    }

    record TreeRef(String sha) {
    }

    record Tree(List<Entry> tree, boolean truncated) {
    }

    record Entry(String path, String type, String sha) {
    }

    record Blob(String content, String encoding) {
    }

    record Pull(int number, String htmlUrl) {
    }

    public Optional<String> branchHead(String branch) {
        HttpResponse<String> response = send("GET", "/git/ref/heads/" + branch, null);
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        return Optional.of(read(check(response), Ref.class).object().sha());
    }

    /**
     * Mọi tệp dưới {@code directory/} ở commit {@code sha}, khóa là đường dẫn tính từ {@code directory/}.
     */
    public Map<String, String> files(String sha, String directory) {
        String treeSha = read(check(send("GET", "/git/commits/" + sha, null)), Commit.class).tree().sha();
        Tree tree = read(check(send("GET", "/git/trees/" + treeSha + "?recursive=1", null)), Tree.class);
        if (tree.truncated()) {
            throw new GitHubException(0, "Repo quá lớn, GitHub cắt danh sách tệp");
        }
        String prefix = directory + "/";
        Map<String, String> files = new LinkedHashMap<>();
        for (Entry entry : tree.tree()) {
            if (entry.type().equals("blob") && entry.path().startsWith(prefix)) {
                files.put(entry.path().substring(prefix.length()), blob(entry.sha()));
            }
        }
        return files;
    }

    private String blob(String sha) {
        return blobs.computeIfAbsent(
                sha,
                s -> {
                    Blob blob = read(check(send("GET", "/git/blobs/" + s, null)), Blob.class);
                    byte[] bytes = Base64.getMimeDecoder().decode(blob.content());
                    return new String(bytes, StandardCharsets.UTF_8);
                });
    }

    /**
     * Ghi {@code files} (đường dẫn trong repo → nội dung) thành một commit con của {@code parent}, rồi đưa nhánh tới
     * commit đó. {@code force} cho phép nhánh nhảy sang commit không nối tiếp đầu nhánh cũ.
     */
    public String commit(String branch, String parent, Map<String, String> files, String message, boolean force) {
        String baseTree = read(check(send("GET", "/git/commits/" + parent, null)), Commit.class).tree().sha();
        List<Map<String, String>> entries = new ArrayList<>();
        files.forEach(
                (path, content) -> entries.add(Map.of("path", path, "mode", "100644", "type", "blob", "content",
                        content)));
        String tree = read(check(send("POST", "/git/trees", Map.of("base_tree", baseTree, "tree", entries))),
                TreeSha.class).sha();
        String commit = read(check(send("POST", "/git/commits",
                Map.of("message", message, "tree", tree, "parents", List.of(parent)))), TreeSha.class).sha();
        HttpResponse<String> moved = send("PATCH", "/git/refs/heads/" + branch, Map.of("sha", commit, "force", force));
        if (moved.statusCode() == 404 || moved.statusCode() == 422 && branchHead(branch).isEmpty()) {
            check(send("POST", "/git/refs", Map.of("ref", "refs/heads/" + branch, "sha", commit)));
        } else {
            check(moved);
        }
        return commit;
    }

    record TreeSha(String sha) {
    }

    /**
     * PR đang mở từ {@code branch}, nếu có.
     */
    public Optional<String> openPullRequest(String branch) {
        String owner = repo.substring(0, repo.indexOf('/'));
        String head = URLEncoder.encode(owner + ":" + branch, StandardCharsets.UTF_8);
        Pull[] pulls = read(check(send("GET", "/pulls?state=open&head=" + head, null)), Pull[].class);
        return pulls.length == 0 ? Optional.empty() : Optional.of(pulls[0].htmlUrl());
    }

    public String createPullRequest(String branch, String base, String title, String body) {
        return read(check(send("POST", "/pulls", Map.of("title", title, "head", branch, "base", base, "body", body))),
                Pull.class).htmlUrl();
    }

    record PullDetail(int number, String htmlUrl, Boolean mergeable, String mergeableState, Head head,
                      String mergedAt, String mergeCommitSha) {
    }

    record Head(String sha) {
    }

    record CheckRuns(int totalCount, List<CheckRun> checkRuns) {
    }

    record CheckRun(String name, String status, String conclusion) {
    }

    record MergeResult(boolean merged, String sha, String message) {
    }

    record Compare(String status) {
    }

    /**
     * PR đang mở từ {@code branch}, đủ chi tiết để biết merge được chưa.
     */
    public Optional<PullDetail> openPull(String branch) {
        Optional<Integer> number = pullNumbers(branch, "open").stream().findFirst();
        return number.map(n -> read(check(send("GET", "/pulls/" + n, null)), PullDetail.class));
    }

    record PullCommit(String sha, CommitMessage commit) {
    }

    record CommitMessage(String message) {
    }

    /**
     * Dòng đầu lời nhắn của các commit trong PR, cũ trước mới sau (tối đa 100).
     */
    public List<String> pullCommits(int number) {
        PullCommit[] commits = read(check(send("GET", "/pulls/" + number + "/commits?per_page=100", null)),
                PullCommit[].class);
        return java.util.Arrays.stream(commits).map(c -> c.commit().message().lines().findFirst().orElse(""))
                .toList();
    }

    /**
     * PR đã merge gần nhất từ {@code branch}, nếu có.
     */
    public Optional<PullDetail> lastMergedPull(String branch) {
        String owner = repo.substring(0, repo.indexOf('/'));
        String head = URLEncoder.encode(owner + ":" + branch, StandardCharsets.UTF_8);
        PullDetail[] pulls = read(check(send("GET",
                "/pulls?state=closed&sort=updated&direction=desc&per_page=10&head=" + head, null)), PullDetail[].class);
        return java.util.Arrays.stream(pulls).filter(p -> p.mergedAt() != null).findFirst();
    }

    private List<Integer> pullNumbers(String branch, String state) {
        String owner = repo.substring(0, repo.indexOf('/'));
        String head = URLEncoder.encode(owner + ":" + branch, StandardCharsets.UTF_8);
        Pull[] pulls = read(check(send("GET", "/pulls?state=" + state + "&head=" + head, null)), Pull[].class);
        return java.util.Arrays.stream(pulls).map(Pull::number).toList();
    }

    /**
     * Kết quả CI của một commit: {@code pending}, {@code success} hoặc {@code failure}; {@code none} khi CI chưa bắt
     * đầu. Repo công khai nên đọc được cả khi token không có quyền Checks.
     */
    public String checks(String sha) {
        HttpResponse<String> response = send("GET", "/commits/" + sha + "/check-runs?per_page=100", null);
        if (response.statusCode() == 403 || response.statusCode() == 404) {
            response = send("GET", "/commits/" + sha + "/check-runs?per_page=100", null, false);
        }
        CheckRuns runs = read(check(response), CheckRuns.class);
        if (runs.checkRuns() == null || runs.checkRuns().isEmpty()) {
            return "none";
        }
        boolean pending = false;
        for (CheckRun run : runs.checkRuns()) {
            if (!"completed".equals(run.status())) {
                pending = true;
            } else if (!java.util.Set.of("success", "skipped", "neutral").contains(run.conclusion())) {
                return "failure";
            }
        }
        return pending ? "pending" : "success";
    }

    /**
     * Gộp PR (squash) nếu đầu nhánh vẫn là {@code sha}, rồi xóa nhánh để lần lưu sau bắt đầu lại từ nhánh chính.
     */
    public String merge(int number, String sha, String title, String branch) {
        HttpResponse<String> response = send("PUT", "/pulls/" + number + "/merge",
                Map.of("merge_method", "squash", "sha", sha, "commit_title", title));
        MergeResult result = read(check(response), MergeResult.class);
        if (!result.merged()) {
            throw new GitHubException(409, "GitHub không gộp được: " + result.message());
        }
        send("DELETE", "/git/refs/heads/" + branch, null);
        return result.sha();
    }

    /**
     * {@code commit} đã nằm trong {@code revision} chưa.
     */
    public boolean contains(String revision, String commit) {
        Compare compare = read(check(send("GET", "/compare/" + commit + "..." + revision, null)), Compare.class);
        return "identical".equals(compare.status()) || "ahead".equals(compare.status());
    }

    private HttpResponse<String> send(String method, String path, Object body) {
        return send(method, path, body, true);
    }

    private HttpResponse<String> send(String method, String path, Object body, boolean authenticated) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(api + "/repos/" + repo + path))
                .timeout(TIMEOUT)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "learninge-admin");
        if (authenticated) {
            request.header("Authorization", "Bearer " + token);
        }
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        }
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new GitHubException(0, "Không gọi được GitHub: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitHubException(0, "Bị ngắt khi gọi GitHub");
        }
    }

    private static HttpResponse<String> check(HttpResponse<String> response) {
        int status = response.statusCode();
        if (status / 100 != 2) {
            String path = response.request().uri().getPath();
            throw new GitHubException(status, "GitHub trả " + status + " cho " + response.request().method() + " "
                    + path + ": " + abbreviate(response.body()));
        }
        return response;
    }

    private static String abbreviate(String text) {
        return text.length() <= 300 ? text : text.substring(0, 300) + "…";
    }

    private static <T> T read(HttpResponse<String> response, Class<T> type) {
        return JSON.readValue(response.body(), type);
    }
}
