package com.learninge.server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.learninge.server.common.notify.DevNotifier;
import com.learninge.server.content.domain.ContentBundle.DeckFile;
import com.learninge.server.content.domain.ContentLock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import tools.jackson.databind.json.JsonMapper;

class AdminApiTest {
    private static final String PROXY = "p".repeat(40);
    private static final JsonMapper JSON = AdminController.JSON;

    private static final String PASSWORD = "mat-khau-dai-12345";

    private static final String ALERT = "https://alert.example/hook";
    private static final String NOTIFY = "https://notify.example/hook";

    private final List<String> alerts = new ArrayList<>();
    private final List<String> notices = new ArrayList<>();
    private FakeGitHub github;
    private WebTestClient anonymous;
    private WebTestClient client;
    private Path users;
    private AdminProperties properties;

    @BeforeEach
    void start(@TempDir Path dir) throws IOException {
        Path content = Path.of(System.getProperty("content.dir"));
        Map<String, String> files = new LinkedHashMap<>();
        try (Stream<Path> paths = Files.walk(content)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                files.put("content-data/" + content.relativize(file).toString().replace('\\', '/'),
                        Files.readString(file));
            }
        }
        files.put("README.md", "# repo");
        github = new FakeGitHub(files);
        users = dir.resolve("admin-users");
        Files.writeString(users, "vinh " + new BCryptPasswordEncoder(4).encode(PASSWORD) + "\n");
        properties = new AdminProperties(FakeGitHub.REPO, "test-token", github.url(), PROXY, users.toString(),
                github.branches.get("main"), "main", "content/admin");
        GitHubClient client = new GitHubClient(properties.githubApi(), properties.repo(), properties.githubToken());
        DevNotifier notifier = new DevNotifier(ALERT, NOTIFY, "test",
                (url, text) -> (url.equals(ALERT) ? alerts : notices).add(text), Clock.systemUTC(), Runnable::run);
        AdminAlerts adminAlerts = new AdminAlerts(notifier, Clock.systemUTC(), 3);
        AdminAuth auth = new AdminAuth(users, PROXY, Clock.systemUTC(), adminAlerts::loginFailed);
        anonymous = WebTestClient.bindToController(new AdminController(
                        new ContentWorkspace(client, properties), auth, client, properties, adminAlerts))
                .webFilter(new AdminGuard(PROXY, auth))
                .configureClient()
                .defaultHeader(AdminGuard.PROXY_TOKEN, PROXY)
                .defaultHeader(AdminGuard.REQUESTED_WITH, "learninge-admin")
                .build();
        this.client = anonymous.mutate().defaultCookie(AdminGuard.COOKIE, login("vinh", PASSWORD)).build();
    }

    private String login(String user, String password) {
        var result = anonymous.post().uri("/api/login").contentType(MediaType.APPLICATION_JSON)
                .bodyValue(JSON.writeValueAsString(Map.of("user", user, "password", password)))
                .exchange().expectStatus().isOk().returnResult(String.class);
        // Cookie đặt bằng header nên đọc thẳng header.
        String header = result.getResponseHeaders().getFirst("Set-Cookie");
        assertThat(header).startsWith(AdminGuard.COOKIE + "=").contains("; HttpOnly", "; Secure", "; SameSite=Strict");
        return header.substring(AdminGuard.COOKIE.length() + 1, header.indexOf(';'));
    }

    @AfterEach
    void stop() {
        github.close();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> get(String path) {
        return JSON.readValue(client.get().uri(path).exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody(), Map.class);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> deck(String code) {
        return (Map<String, Object>) get("/api/decks/" + code).get("deck");
    }

    private WebTestClient.ResponseSpec put(String code, String sha, Map<String, Object> deck) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sha", sha);
        body.put("deck", deck.get("deck"));
        body.put("source", deck.get("source"));
        body.put("words", deck.get("words"));
        return client.put().uri("/api/decks/" + code)
                .header(AdminGuard.REQUESTED_WITH, "learninge-admin")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(JSON.writeValueAsString(body))
                .exchange();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> withWord(Map<String, Object> deck, String term, String meaning) {
        Map<String, Object> copy = new LinkedHashMap<>(deck);
        List<Object> words = new ArrayList<>((List<Object>) deck.get("words"));
        Map<String, Object> word = new LinkedHashMap<>();
        word.put("uid", null);
        word.put("term", term);
        word.put("meaning", meaning);
        words.add(word);
        copy.put("words", words);
        return copy;
    }

    private String sha() {
        return (String) get("/api/state").get("sha");
    }

    @Test
    void requestsWithoutCaddysKeyOrWritesWithoutTheHeaderAreRefused() {
        client.mutate().defaultHeader(AdminGuard.PROXY_TOKEN, "wrong").build()
                .get().uri("/api/state").exchange().expectStatus().isForbidden();
        WebTestClient noHeader = WebTestClient.bindToController(new Object())
                .webFilter(new AdminGuard(PROXY, new AdminAuth(users, PROXY, Clock.systemUTC())))
                .configureClient().defaultHeader(AdminGuard.PROXY_TOKEN, PROXY).build();
        noHeader.post().uri("/api/login").contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange().expectStatus().isForbidden();
        assertThat(github.requests).isEmpty();
    }

    @Test
    void withoutLoginApiSays401AndPagesGoToTheLoginPage() {
        anonymous.get().uri("/api/state").exchange().expectStatus().isUnauthorized();
        anonymous.get().uri("/").exchange().expectStatus().isSeeOther()
                .expectHeader().location("/login.html");
        anonymous.mutate().defaultCookie(AdminGuard.COOKIE, "forged.cookie").build()
                .get().uri("/api/state").exchange().expectStatus().isUnauthorized();
        assertThat(github.requests).isEmpty();
    }

    @Test
    void wrongPasswordIsRefusedAndRepeatedTriesAreSlowedDown() {
        for (int i = 0; i < AdminAuth.FAILURES_PER_MINUTE; i++) {
            anonymous.post().uri("/api/login").contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"user\":\"vinh\",\"password\":\"sai\"}").exchange().expectStatus().isUnauthorized();
        }
        anonymous.post().uri("/api/login").contentType(MediaType.APPLICATION_JSON)
                .bodyValue(JSON.writeValueAsString(Map.of("user", "vinh", "password", PASSWORD)))
                .exchange().expectStatus().isEqualTo(429);
    }

    @Test
    void changingThePasswordEndsOldSessions() throws IOException, InterruptedException {
        client.get().uri("/api/state").exchange().expectStatus().isOk();
        Thread.sleep(20);
        Files.writeString(users, "vinh " + new BCryptPasswordEncoder(4).encode("mat-khau-moi-12345") + "\n");
        Files.setLastModifiedTime(users, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000));
        client.get().uri("/api/state").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void stateListsDecksFromMainBeforeAnySave() {
        Map<String, Object> state = get("/api/state");
        assertThat(state.get("pull_request")).isNull();
        assertThat(state.get("user")).isEqualTo("vinh");
        assertThat((List<?>) state.get("decks")).hasSizeGreaterThanOrEqualTo(10);
    }

    @Test
    @SuppressWarnings("unchecked")
    void savingCommitsToTheAdminBranchAndOpensOnePullRequest() {
        String main = github.branches.get("main");
        Map<String, Object> first = JSON.readValue(put("T05", sha(), withWord(deck("T05"), "zeppelin", "khí cầu"))
                .expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody(), Map.class);

        assertThat((List<String>) first.get("changes")).singleElement().asString().startsWith("+ T05-").endsWith("zeppelin");
        assertThat(github.pulls).hasSize(1);
        assertThat(github.commits.get(github.branches.get("content/admin")).parent()).isEqualTo(main);
        assertThat(github.commits.get(github.branches.get("content/admin")).message())
                .contains("content(T05): +1 từ").contains("vinh");
        Map<String, String> files = github.filesAt("content/admin");
        DeckFile saved = ContentWorkspace.parse(strip(files)).decks().stream()
                .filter(d -> d.deck().code().equals("T05")).findFirst().orElseThrow();
        ContentLock lock = ContentLock.parse(files.get("content-data/content.lock"));
        assertThat(lock.items().get("T05").version()).isEqualTo(saved.deck().version()).isEqualTo(first.get("version"));
        assertThat(files.get("README.md")).isEqualTo("# repo");

        // Lần lưu thứ hai đọc từ nhánh admin và dồn vào cùng PR.
        Map<String, Object> state = get("/api/state");
        assertThat(state.get("pull_request")).isEqualTo(first.get("pull_request"));
        String before = github.branches.get("content/admin");
        put("T06", (String) state.get("sha"), withWord(deck("T06"), "quokka", "chuột túi nhỏ")).expectStatus().isOk();
        assertThat(github.pulls).hasSize(1);
        assertThat(github.commits.get(github.branches.get("content/admin")).parent()).isEqualTo(before);
        assertThat(deck("T05").get("words").toString()).contains("zeppelin");
    }

    @Test
    void saveBasedOnAnOldReadIsRefused() {
        String old = sha();
        Map<String, Object> t05 = deck("T05");
        put("T05", old, withWord(t05, "zeppelin", "khí cầu")).expectStatus().isOk();
        String head = github.branches.get("content/admin");

        put("T05", old, withWord(t05, "airship", "khí cầu")).expectStatus().isEqualTo(409);
        assertThat(github.branches.get("content/admin")).isEqualTo(head);
    }

    @Test
    void invalidContentIsRefusedAndNothingIsWritten() {
        String body = put("T05", sha(), withWord(deck("T05"), "x".repeat(51), "quá dài"))
                .expectStatus().isBadRequest().expectBody(String.class).returnResult().getResponseBody();
        assertThat(body).contains("errors");
        assertThat(github.branches).doesNotContainKey("content/admin");
        assertThat(github.pulls).isEmpty();
    }

    @Test
    void afterThePullRequestIsClosedTheNextSaveStartsAgainFromMain() {
        put("T05", sha(), withWord(deck("T05"), "zeppelin", "khí cầu")).expectStatus().isOk();
        github.pulls.clear();
        String main = github.branches.get("main");

        put("T06", sha(), withWord(deck("T06"), "quokka", "chuột túi nhỏ")).expectStatus().isOk();

        assertThat(github.commits.get(github.branches.get("content/admin")).parent()).isEqualTo(main);
        assertThat(github.pulls).hasSize(1);
        assertThat(deck("T05").get("words").toString()).doesNotContain("zeppelin");
    }

    @Test
    @SuppressWarnings("unchecked")
    void newDeckCanBeCreated() {
        Map<String, Object> deck = new LinkedHashMap<>();
        deck.put("code", "T16");
        deck.put("version", 1);
        deck.put("name", "Thời tiết");
        deck.put("name_en", "Weather");
        deck.put("language", "en");
        deck.put("level", "A1");
        deck.put("sort_order", 116);
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("deck", deck);
        file.put("source", "Tự soạn");
        file.put("words", List.of(Map.of("term", "rain", "meaning", "mưa")));

        Map<String, Object> saved = JSON.readValue(put("T16", sha(), file).expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody(), Map.class);

        assertThat((List<String>) saved.get("changes")).containsExactly("+ T16-0001 rain");
        assertThat(github.filesAt("content/admin")).containsKey("content-data/decks/T16.json");
    }

    @Test
    void csvRoundTrip() {
        String csv = client.get().uri("/api/decks/T05/csv").exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
        assertThat(csv).startsWith("﻿uid,term");
        String parsed = client.post().uri("/api/csv").header(AdminGuard.REQUESTED_WITH, "learninge-admin")
                .contentType(MediaType.TEXT_PLAIN).bodyValue(csv)
                .exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
        assertThat(parsed).contains("T05-0001");
        client.post().uri("/api/csv").header(AdminGuard.REQUESTED_WITH, "learninge-admin")
                .contentType(MediaType.TEXT_PLAIN).bodyValue("term,meaning\na,b")
                .exchange().expectStatus().isBadRequest();
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishWaitsForGreenCiThenMergesAndDeletesTheBranch() {
        put("T05", sha(), withWord(deck("T05"), "zeppelin", "khí cầu")).expectStatus().isOk();
        String head = github.branches.get("content/admin");

        Map<String, Object> pending = (Map<String, Object>) get("/api/status").get("pending");
        assertThat(pending.get("checks")).isEqualTo("none");
        client.post().uri("/api/publish").exchange().expectStatus().isEqualTo(409);

        github.checkRuns.put(head, List.of(Map.of("name", "build", "status", "in_progress")));
        assertThat(((Map<String, Object>) get("/api/status").get("pending")).get("checks")).isEqualTo("pending");
        client.post().uri("/api/publish").exchange().expectStatus().isEqualTo(409);
        assertThat(github.branches.get("main")).isEqualTo(properties.revision());

        github.checkRuns.put(head, List.of(Map.of("name", "build", "status", "completed", "conclusion", "success"),
                Map.of("name", "images", "status", "completed", "conclusion", "skipped")));
        client.post().uri("/api/publish").exchange().expectStatus().isOk();
        assertThat(notices).singleElement().asString().startsWith("LearningE test: Đưa lên app: đã gộp PR #")
                .doesNotContain("vinh");

        assertThat(github.branches).doesNotContainKey("content/admin");
        assertThat(github.filesAt("main").get("content-data/decks/T05.json")).contains("zeppelin");
        Map<String, Object> status = get("/api/status");
        assertThat(status.get("pending")).isNull();
        // Server vẫn chạy commit cũ: chưa lên app.
        assertThat(((Map<String, Object>) status.get("published")).get("live")).isEqualTo(false);

        // Lần lưu sau bắt đầu lại từ main đã có zeppelin, mở PR mới.
        put("T06", sha(), withWord(deck("T06"), "quokka", "chuột túi nhỏ")).expectStatus().isOk();
        assertThat(github.pulls).hasSize(2);
        assertThat(deck("T05").get("words").toString()).contains("zeppelin");
    }

    @Test
    void failedCiBlocksPublishing() {
        put("T05", sha(), withWord(deck("T05"), "zeppelin", "khí cầu")).expectStatus().isOk();
        github.checkRuns.put(github.branches.get("content/admin"),
                List.of(Map.of("name", "build", "status", "completed", "conclusion", "failure")));
        String body = client.post().uri("/api/publish").exchange().expectStatus().isEqualTo(409)
                .expectBody(String.class).returnResult().getResponseBody();
        assertThat(body).contains("CI báo lỗi");
        assertThat(github.branches.get("main")).isEqualTo(properties.revision());
        client.post().uri("/api/publish").exchange().expectStatus().isEqualTo(409);
        assertThat(notices).singleElement().asString().contains("Đưa lên app chưa được (PR #", "CI báo lỗi");
    }

    @Test
    void manyFailedAdminLoginsRaiseOneAlertWithoutNamesOrIps() {
        for (int i = 0; i < 4; i++) {
            anonymous.post().uri("/api/login").contentType(MediaType.APPLICATION_JSON)
                    .header("X-Forwarded-For", "203.0.113." + (i + 1))
                    .bodyValue(JSON.writeValueAsString(Map.of("user", "vinh", "password", "sai-" + i)))
                    .exchange().expectStatus().isUnauthorized();
        }
        assertThat(alerts).singleElement().asString()
                .isEqualTo("LearningE test: Bảo mật: trang admin bị đăng nhập sai hơn 3 lần trong 10 phút");
        anonymous.post().uri("/api/login").contentType(MediaType.APPLICATION_JSON)
                .header("X-Forwarded-For", "203.0.113.9")
                .bodyValue(JSON.writeValueAsString(Map.of("user", "x", "password", "y")))
                .exchange().expectStatus().isUnauthorized();
        assertThat(alerts).hasSize(1);
    }

    @Test
    void indexListsEveryWordForSearching() {
        assertThat(client.get().uri("/api/index").exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody()).contains("T05-0001");
    }

    private static Map<String, String> strip(Map<String, String> files) {
        Map<String, String> content = new LinkedHashMap<>();
        files.forEach((path, text) -> {
            if (path.startsWith("content-data/")) {
                content.put(path.substring("content-data/".length()), text);
            }
        });
        return content;
    }
}
