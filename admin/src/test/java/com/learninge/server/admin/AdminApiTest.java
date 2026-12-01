package com.learninge.server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.learninge.server.content.domain.ContentBundle.DeckFile;
import com.learninge.server.content.domain.ContentLock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import tools.jackson.databind.json.JsonMapper;

class AdminApiTest {
    private static final String PROXY = "p".repeat(40);
    private static final JsonMapper JSON = AdminController.JSON;

    private FakeGitHub github;
    private WebTestClient client;

    @BeforeEach
    void start() throws IOException {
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
        AdminProperties properties =
                new AdminProperties(FakeGitHub.REPO, "test-token", github.url(), PROXY, "main", "content/admin");
        ContentWorkspace workspace = new ContentWorkspace(
                new GitHubClient(properties.githubApi(), properties.repo(), properties.githubToken()), properties);
        client = WebTestClient.bindToController(new AdminController(workspace))
                .webFilter(new AdminGuard(PROXY))
                .configureClient()
                .defaultHeader(AdminGuard.PROXY_TOKEN, PROXY)
                .defaultHeader(AdminGuard.USER, "vinh")
                .build();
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
        WebTestClient direct = client.mutate().defaultHeader(AdminGuard.PROXY_TOKEN, "wrong").build();
        direct.get().uri("/api/state").exchange().expectStatus().isForbidden();
        client.put().uri("/api/decks/T05").contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange().expectStatus().isForbidden();
        assertThat(github.requests).isEmpty();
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
