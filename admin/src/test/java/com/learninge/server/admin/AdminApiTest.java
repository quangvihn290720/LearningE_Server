package com.learninge.server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.learninge.server.common.notify.DevNotifier;
import com.learninge.server.content.domain.ContentBundle;
import com.learninge.server.content.domain.ContentBundle.DeckFile;
import com.learninge.server.content.domain.ContentBundle.Exam;
import com.learninge.server.content.domain.ContentLock;
import com.learninge.server.content.service.ContentReader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
    /**
     * Nội dung thật của repo mà GitHub giả bắt đầu với: test so với nó thay vì đếm cứng số câu, số đề.
     */
    private ContentBundle content;
    private ContentLock contentLock;

    @BeforeEach
    void start(@TempDir Path dir) throws IOException {
        Path content = Path.of(System.getProperty("content.dir"));
        this.content = ContentReader.read(content);
        this.contentLock = ContentLock.parse(Files.readString(content.resolve("content.lock")));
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
        // T999: mã admin không bao giờ gợi ý, nên không đụng bộ thật dù nội dung thật thêm bộ mới.
        assertThat(contentLock.items()).doesNotContainKey("T999");
        Map<String, Object> deck = new LinkedHashMap<>();
        deck.put("code", "T999");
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

        Map<String, Object> saved = JSON.readValue(put("T999", sha(), file).expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody(), Map.class);

        assertThat((List<String>) saved.get("changes")).containsExactly("+ T999-0001 rain");
        assertThat(github.filesAt("content/admin")).containsKey("content-data/decks/T999.json");
    }

    // --- CSV bộ từ ------------------------------------------------------------------------------

    private WebTestClient.ResponseSpec postCsv(String path, String csv) {
        return client.post().uri(path).header(AdminGuard.REQUESTED_WITH, "learninge-admin")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).bodyValue(csv)
                .exchange();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> json(WebTestClient.ResponseSpec response) {
        return JSON.readValue(response.expectBody(String.class).returnResult().getResponseBody(), Map.class);
    }

    @Test
    void deckCsvUsesTheAppColumnsAndReadsBackUnchanged() {
        String csv = client.get().uri("/api/decks/T05/csv").exchange().expectStatus().isOk()
                .expectHeader().valueMatches("Content-Disposition", ".*T05.csv.*")
                .expectBody(String.class).returnResult().getResponseBody();
        assertThat(csv).startsWith("﻿term,reading,meaning,example,example_translation,uid\r\n");

        Map<String, Object> preview = json(postCsv("/api/decks/T05/csv/preview?mode=replace", csv)
                .expectStatus().isOk());
        assertThat(preview.get("counts")).isEqualTo(Map.of("added", 0, "changed", 0, "removed", 0,
                "unchanged", ((List<?>) deck("T05").get("words")).size()));
        client.get().uri("/api/decks/T99/csv").exchange().expectStatus().isNotFound();
    }

    @Test
    @SuppressWarnings("unchecked")
    void deckCsvPreviewShowsAddsChangesRemovesAndBadLinesWithoutWriting() {
        List<Map<String, Object>> words = deckWords("T05");
        String term = (String) words.getFirst().get("term");
        String meaning = (String) words.getFirst().get("meaning");
        Map<String, Object> preview = json(postCsv("/api/decks/T05/csv/preview?mode=replace",
                "﻿term;meaning\n" + cell(term) + ";" + cell(meaning + " (sửa)")
                        + "\nzeppelin;khí cầu\n;thiếu từ\n").expectStatus().isOk());

        Map<String, Object> counts = (Map<String, Object>) preview.get("counts");
        assertThat(counts.get("added")).isEqualTo(1);
        assertThat(counts.get("changed")).isEqualTo(1);
        assertThat(counts.get("removed")).isEqualTo(words.size() - 1);
        assertThat((List<String>) preview.get("row_errors")).containsExactly("Dòng 4: thiếu từ (cột term)");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) preview.get("rows");
        assertThat(rows.getFirst()).containsEntry("line", 2).containsEntry("kind", "~");
        assertThat(github.requests).noneMatch(r -> r.startsWith("POST") || r.startsWith("PATCH"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void previewAlsoReportsContentRulesAndANewDeckStartsEmpty() {
        Map<String, Object> tooLong = json(postCsv("/api/decks/T05/csv/preview",
                "term,meaning\n" + "x".repeat(51) + ",quá dài\n").expectStatus().isOk());
        assertThat((List<String>) tooLong.get("errors")).anyMatch(e -> e.contains("term dài quá 50"));

        assertThat(contentLock.items()).doesNotContainKey("T999");
        Map<String, Object> fresh = json(postCsv("/api/decks/T999/csv/preview?language=en",
                "rain,mưa\nsnow,tuyết\n").expectStatus().isOk());
        assertThat(fresh.get("exists")).isEqualTo(false);
        assertThat((List<?>) fresh.get("items")).hasSize(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void deckCsvImportSavesLikeAnEdit() {
        Map<String, Object> saved = json(postCsv("/api/decks/T05/csv/import?mode=add&sha=" + sha(),
                "term,reading,meaning\nzeppelin,/ˈzep.əl.ɪn/,khí cầu\n").expectStatus().isOk());

        assertThat((List<String>) saved.get("changes")).singleElement().asString().endsWith("zeppelin");
        assertThat(github.commits.get(github.branches.get("content/admin")).message())
                .contains("content(T05): +1 từ");
        assertThat(deck("T05").get("words").toString()).contains("khí cầu");
    }

    @Test
    @SuppressWarnings("unchecked")
    void downloadableTemplatesAreValid() throws IOException {
        for (String[] template : new String[][]{{"mau-bo-tu.csv", "/api/decks/T05/csv/preview"},
                {"mau-de-thi.csv", "/api/exams/E01/csv/preview"}}) {
            String csv;
            try (var in = getClass().getResourceAsStream("/static/" + template[0])) {
                csv = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            assertThat(csv).startsWith("﻿");
            Map<String, Object> preview = json(postCsv(template[1], csv).expectStatus().isOk());
            assertThat((List<?>) preview.get("row_errors")).as(template[0]).isEmpty();
            assertThat((List<?>) preview.get("errors")).as(template[0]).isEmpty();
            assertThat((int) ((Map<String, Object>) preview.get("counts")).get("added")).isGreaterThan(0);
        }
        // Cách "thêm và sửa": thứ không có trong tệp vẫn tính là giữ nguyên.
        Map<String, Object> counts = (Map<String, Object>) json(postCsv("/api/decks/T05/csv/preview",
                "term,meaning\nzeppelin,khí cầu\n").expectStatus().isOk()).get("counts");
        assertThat(counts.get("unchanged")).isEqualTo(((List<?>) deck("T05").get("words")).size());
    }

    @Test
    void deckCsvImportRefusesBadLinesStaleReadsAndUnknownDecks() {
        String body = postCsv("/api/decks/T05/csv/import?sha=" + sha(), "term,meaning\nzeppelin,\n")
                .expectStatus().isBadRequest().expectBody(String.class).returnResult().getResponseBody();
        assertThat(body).contains("Dòng 2: thiếu nghĩa");
        postCsv("/api/decks/T05/csv/import?sha=" + sha(), "term,meaning\n" + cell((String) deckWords("T05").getFirst().get("term")) + ","
                + cell((String) deckWords("T05").getFirst().get("meaning")) + "\n")
                .expectStatus().isBadRequest();
        postCsv("/api/decks/T05/csv/import?sha=old", "term,meaning\nzeppelin,khí cầu\n")
                .expectStatus().isEqualTo(409);
        postCsv("/api/decks/T99/csv/import?sha=" + sha(), "term,meaning\nzeppelin,khí cầu\n")
                .expectStatus().isNotFound();
        postCsv("/api/decks/T05/csv/preview?mode=merge", "term,meaning\nzeppelin,khí cầu\n")
                .expectStatus().isBadRequest();
        assertThat(github.branches).doesNotContainKey("content/admin");
    }

    // --- Đề thi ----------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private Map<String, Object> exam(String code) {
        return (Map<String, Object>) get("/api/exams/" + code).get("exam");
    }

    private WebTestClient.ResponseSpec putExam(String code, String sha, Map<String, Object> exam) {
        return client.put().uri("/api/exams/" + code)
                .header(AdminGuard.REQUESTED_WITH, "learninge-admin")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(JSON.writeValueAsString(Map.of("sha", sha, "exam", exam)))
                .exchange();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> withQuestion(Map<String, Object> exam, String text, List<String> options,
                                                    int correct) {
        Map<String, Object> copy = new LinkedHashMap<>(exam);
        List<Object> questions = new ArrayList<>((List<Object>) exam.get("questions"));
        Map<String, Object> question = new LinkedHashMap<>();
        question.put("number", questions.size() + 1);
        question.put("question", text);
        question.put("options", options);
        question.put("correct_index", correct);
        questions.add(question);
        copy.put("questions", questions);
        return copy;
    }

    private Exam realExam(String code) {
        return content.exams().stream().filter(e -> e.code().equals(code)).findFirst().orElseThrow();
    }

    /**
     * Mã chưa từng dùng kế tiếp theo {@code content.lock} thật, ví dụ E04 khi đã có E01..E03.
     */
    private String nextCode(String letter) {
        int max = contentLock.items().keySet().stream()
                .filter(code -> code.matches(letter + "[0-9]{2,3}"))
                .mapToInt(code -> Integer.parseInt(code.substring(1)))
                .max()
                .orElse(0);
        return letter + "%02d".formatted(max + 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void examsAreListedWithTheDecksAndCanBeRead() {
        Map<String, Object> state = get("/api/state");
        List<Map<String, Object>> exams = (List<Map<String, Object>>) state.get("exams");
        assertThat(exams).hasSize(content.exams().size());
        assertThat(exams).extracting(e -> ((Map<String, Object>) e.get("exam")).get("code"))
                .containsExactlyElementsOf(content.exams().stream().map(Exam::code).toList());
        String source = ContentReader.exams(github.filesAt("main").get("content-data/exams.json")).source();
        assertThat(exams.getFirst())
                .containsEntry("questions", realExam("E01").questions().size())
                .containsEntry("sample", source.startsWith("Dữ liệu mẫu"));
        assertThat(state.get("next_exam_code")).isEqualTo(nextCode("E"));
        assertThat(state.get("next_deck_code")).isEqualTo(nextCode("T"));
        assertThat(contentLock.items()).doesNotContainKeys(nextCode("E"), nextCode("T"));
        assertThat((List<?>) get("/api/exams").get("exams")).hasSize(content.exams().size());
        assertThat((List<?>) exam("E01").get("questions")).hasSize(realExam("E01").questions().size());
        client.get().uri("/api/exams/E99").exchange().expectStatus().isNotFound();
    }

    @Test
    @SuppressWarnings("unchecked")
    void savingAnExamCommitsExamsJsonAndTheLockInTheSamePullRequest() {
        int count = realExam("E01").questions().size();
        int version = contentLock.items().get("E01").version();
        Map<String, Object> saved = json(putExam("E01", sha(), withQuestion(exam("E01"), "Which word means hạn chót?",
                List.of(" deadline ", "budget", "invoice", "agenda"), 0)).expectStatus().isOk());

        assertThat((List<String>) saved.get("changes"))
                .containsExactly("+ câu " + (count + 1) + " Which word means hạn chót?");
        assertThat(saved.get("version")).isEqualTo(version + 1);
        assertThat(github.pulls).hasSize(1);
        assertThat(github.commits.get(github.branches.get("content/admin")).message())
                .contains("content(E01): +1 câu").contains("vinh");
        Map<String, String> files = github.filesAt("content/admin");
        assertThat(files.get("content-data/exams.json")).contains("\"options\": [\"deadline\", \"budget\"");
        assertThat(ContentLock.parse(files.get("content-data/content.lock")).items().get("E01").version())
                .isEqualTo(version + 1);
        // Các đề khác giữ nguyên từng chữ.
        assertThat(ContentReader.exams(files.get("content-data/exams.json")).tests().stream()
                .filter(e -> !e.code().equals("E01")).toList())
                .isEqualTo(content.exams().stream().filter(e -> !e.code().equals("E01")).toList());
        assertThat((List<?>) exam("E01").get("questions")).hasSize(count + 1);

        // Lưu bộ từ sau đó vào cùng PR, và trạng thái liệt kê cả hai lần lưu.
        put("T05", sha(), withWord(deck("T05"), "zeppelin", "khí cầu")).expectStatus().isOk();
        Map<String, Object> pending = (Map<String, Object>) get("/api/status").get("pending");
        assertThat((List<String>) pending.get("changes")).containsExactly("E01: +1 câu · vinh", "T05: +1 từ · vinh");
    }

    @Test
    @SuppressWarnings("unchecked")
    void newExamCanBeCreated() {
        String code = (String) get("/api/state").get("next_exam_code");
        assertThat(code).isEqualTo(nextCode("E"));
        Map<String, Object> exam = new LinkedHashMap<>();
        exam.put("code", code);
        exam.put("version", 1);
        exam.put("exam_tag", "IELTS");
        exam.put("title", "Đề thử của test");
        exam.put("duration_sec", 1200);
        exam.put("sort_order", 99);
        exam.put("questions", List.of(Map.of("number", 1, "question", "Pick the noun",
                "options", List.of("run", "dog", "red", "fast"), "correct_index", 1)));

        Map<String, Object> saved = json(putExam(code, sha(), exam).expectStatus().isOk());

        assertThat(saved.get("version")).isEqualTo(1);
        assertThat((List<String>) saved.get("changes")).containsExactly("+ câu 1 Pick the noun");
        List<Exam> written = ContentReader.exams(github.filesAt("content/admin").get("content-data/exams.json"))
                .tests();
        assertThat(written).extracting(Exam::code).endsWith(code);
        // Đề cũ giữ nguyên, đề mới thêm vào cuối.
        assertThat(written.subList(0, written.size() - 1)).isEqualTo(content.exams());
    }

    @Test
    void invalidExamsAreRefusedAndNothingIsWritten() {
        Map<String, Object> e01 = exam("E01");
        String body = putExam("E01", sha(), withQuestion(e01, "Three options?", List.of("a", "b", "c"), 0))
                .expectStatus().isBadRequest().expectBody(String.class).returnResult().getResponseBody();
        assertThat(body).contains("phải có 4 lựa chọn");
        putExam("E01", sha(), withQuestion(e01, "Wrong answer?", List.of("a", "b", "c", "d"), 4))
                .expectStatus().isBadRequest();
        putExam("E01", sha(), e01).expectStatus().isBadRequest();
        Map<String, Object> tagless = new LinkedHashMap<>(e01);
        tagless.put("exam_tag", "HSK");
        putExam("E01", sha(), tagless).expectStatus().isBadRequest();
        putExam("X02", sha(), e01).expectStatus().isBadRequest();
        assertThat(github.branches).doesNotContainKey("content/admin");
    }

    @Test
    @SuppressWarnings("unchecked")
    void examCsvExportPreviewAndImport() {
        String csv = client.get().uri("/api/exams/E01/csv").exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
        assertThat(csv).startsWith("﻿question,option_a,option_b,option_c,option_d,correct,explanation\r\n");

        String file = "﻿question;option_a;option_b;option_c;option_d;correct;explanation\r\n"
                + "Which word means hạn chót?;deadline;budget;invoice;agenda;A;deadline = hạn chót\r\n"
                + "Wrong letter?;a;b;c;d;E;\r\n";
        Map<String, Object> preview = json(postCsv("/api/exams/E01/csv/preview", file).expectStatus().isOk());
        assertThat((List<String>) preview.get("row_errors"))
                .containsExactly("Dòng 3: đáp án đúng phải là A, B, C hoặc D (hoặc 1–4), đang là \"E\"");
        postCsv("/api/exams/E01/csv/import?sha=" + sha(), file).expectStatus().isBadRequest();

        String good = file.substring(0, file.indexOf("Wrong letter"));
        Map<String, Object> saved = json(postCsv("/api/exams/E01/csv/import?mode=add&sha=" + sha(), good)
                .expectStatus().isOk());
        assertThat((List<String>) saved.get("changes")).containsExactly(
                "+ câu " + (realExam("E01").questions().size() + 1) + " Which word means hạn chót?");
        assertThat(github.filesAt("content/admin").get("content-data/exams.json")).contains("deadline = hạn chót\"");
    }

    @Test
    void brokenRequestsGetAFriendlyMessage() {
        String body = client.put().uri("/api/exams/E01").header(AdminGuard.REQUESTED_WITH, "learninge-admin")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"sha\": \"x\", \"lạ\": true}")
                .exchange().expectStatus().isBadRequest().expectBody(String.class).returnResult().getResponseBody();
        assertThat(body).contains("Dữ liệu gửi lên không đúng dạng");
    }

    @Test
    void newWriteEndpointsNeedLoginAndTheHeader() {
        String sha = sha();
        String exam = JSON.writeValueAsString(Map.of("sha", sha, "exam", exam("E01")));
        String csv = "term,meaning\nzeppelin,khí cầu\n";
        WebTestClient noHeader = client.mutate().defaultHeaders(h -> h.remove(AdminGuard.REQUESTED_WITH)).build();
        WebTestClient stranger = anonymous;
        for (WebTestClient web : List.of(noHeader, stranger)) {
            int expected = web == noHeader ? 403 : 401;
            web.put().uri("/api/exams/E01").contentType(MediaType.APPLICATION_JSON).bodyValue(exam)
                    .exchange().expectStatus().isEqualTo(expected);
            web.post().uri("/api/decks/T05/csv/import?sha=" + sha).contentType(MediaType.TEXT_PLAIN).bodyValue(csv)
                    .exchange().expectStatus().isEqualTo(expected);
            web.post().uri("/api/exams/E01/csv/import?sha=" + sha).contentType(MediaType.TEXT_PLAIN).bodyValue(csv)
                    .exchange().expectStatus().isEqualTo(expected);
            web.post().uri("/api/exams/E01/csv/preview").contentType(MediaType.TEXT_PLAIN).bodyValue(csv)
                    .exchange().expectStatus().isEqualTo(expected);
        }
        anonymous.get().uri("/api/exams").exchange().expectStatus().isUnauthorized();
        anonymous.get().uri("/api/exams/E01/csv").exchange().expectStatus().isUnauthorized();
        assertThat(github.branches).doesNotContainKey("content/admin");
        assertThat(github.pulls).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void reorderingQuestionsByCsvIsPreviewedWithAWarningAndCanBeSaved() {
        String csv = client.get().uri("/api/exams/E01/csv").exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
        List<String> lines = new ArrayList<>(csv.lines().toList());
        lines.add(lines.remove(1));
        String reordered = String.join("\r\n", lines) + "\r\n";
        List<ContentBundle.Question> questions = realExam("E01").questions();
        // Mỗi câu một dòng: tệp phải có đúng tiêu đề + số câu, không thì phép đổi chỗ trên không như ý.
        assertThat(lines).hasSize(questions.size() + 1);

        Map<String, Object> preview = json(postCsv("/api/exams/E01/csv/preview?mode=replace", reordered)
                .expectStatus().isOk());
        assertThat(preview.get("changed")).isEqualTo(true);
        assertThat((List<?>) preview.get("rows")).isEmpty();
        assertThat((List<String>) preview.get("warnings"))
                .anyMatch(w -> w.contains("câu 1 → " + questions.size()) && w.contains("tạo đề mới rồi ẩn đề này"));

        Map<String, Object> saved = json(postCsv("/api/exams/E01/csv/import?mode=replace&sha=" + sha(), reordered)
                .expectStatus().isOk());
        assertThat((List<String>) saved.get("warnings")).anyMatch(w -> w.contains("đổi số thứ tự"));
        assertThat(saved.get("summary")).isEqualTo("đổi thứ tự câu");
        assertThat(github.commits.get(github.branches.get("content/admin")).message())
                .contains("content(E01): đổi thứ tự câu");
        assertThat(((List<Map<String, Object>>) exam("E01").get("questions")).getLast().get("question"))
                .isEqualTo(questions.getFirst().question());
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
        assertThat(notices).singleElement().asString().startsWith("📢 [Tin] LearningE test: Đưa lên app: đã gộp PR #")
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
        assertThat(body).contains("báo lỗi");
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
                .isEqualTo("🚨 [Cảnh báo] LearningE test: Bảo mật: trang admin bị đăng nhập sai hơn 3 lần trong 10 phút");
        anonymous.post().uri("/api/login").contentType(MediaType.APPLICATION_JSON)
                .header("X-Forwarded-For", "203.0.113.9")
                .bodyValue(JSON.writeValueAsString(Map.of("user", "x", "password", "y")))
                .exchange().expectStatus().isUnauthorized();
        assertThat(alerts).hasSize(1);
    }

    @Test
    void indexListsEveryWordForSearching() {
        assertThat(client.get().uri("/api/index").exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody()).contains((String) deckWords("T05").getFirst().get("uid"));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> deckWords(String code) {
        return (List<Map<String, Object>>) deck(code).get("words");
    }

    private static String cell(String value) {
        return '"' + value.replace("\"", "\"\"") + '"';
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
