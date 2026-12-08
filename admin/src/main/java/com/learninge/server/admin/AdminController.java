package com.learninge.server.admin;

import com.learninge.server.content.domain.ContentBundle;
import com.learninge.server.content.domain.ContentBundle.Deck;
import com.learninge.server.content.domain.ContentBundle.DeckFile;
import com.learninge.server.content.domain.ContentBundle.Exam;
import com.learninge.server.content.domain.ContentBundle.Question;
import com.learninge.server.content.domain.ContentBundle.Word;
import com.learninge.server.content.edit.ContentEditor;
import com.learninge.server.content.edit.CsvImport;
import com.learninge.server.content.edit.QuestionCsv;
import com.learninge.server.content.edit.WordCsv;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * API của trang admin. Gọi GitHub là việc chặn nên chạy trên luồng riêng.
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminController {
    private static final Logger log = LoggerFactory.getLogger(AdminController.class);
    private static final String SAMPLE = "Dữ liệu mẫu";
    private static final Pattern ADMIN_COMMIT = Pattern.compile("content\\((\\w+)\\): (.*) — (.*) qua trang admin");
    static final JsonMapper JSON =
            JsonMapper.builder()
                    .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .build();

    private final ContentWorkspace workspace;
    private final AdminAuth auth;
    private final GitHubClient github;
    private final AdminProperties properties;
    private final AdminAlerts alerts;

    public AdminController(ContentWorkspace workspace, AdminAuth auth, GitHubClient github,
                           AdminProperties properties, AdminAlerts alerts) {
        this.workspace = workspace;
        this.auth = auth;
        this.github = github;
        this.properties = properties;
        this.alerts = alerts;
    }

    record LoginRequest(String user, String password) {
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<String>> login(@RequestBody String json, ServerWebExchange exchange) {
        String ip = AdminGuard.clientIp(exchange.getRequest());
        return call(() -> {
            LoginRequest request = JSON.readValue(json, LoginRequest.class);
            AdminAuth.Login login = auth.login(request.user(), request.password(), ip);
            if (login.retryAfterSeconds() > 0) {
                return error(HttpStatus.TOO_MANY_REQUESTS,
                        List.of("Sai quá nhiều lần, thử lại sau " + login.retryAfterSeconds() + " giây"));
            }
            if (login.cookie().isEmpty()) {
                log.info("admin_login_failed ip={}", ip);
                return error(HttpStatus.UNAUTHORIZED, List.of("Sai tên hoặc mật khẩu"));
            }
            log.info("admin_login user={} ip={}", request.user().strip(), ip);
            return ResponseEntity.ok()
                    .header(HttpHeaders.SET_COOKIE, cookie(login.cookie().get(), AdminAuth.SESSION).toString())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{}");
        });
    }

    @PostMapping("/logout")
    Mono<ResponseEntity<String>> logout() {
        return Mono.just(ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body("{}"));
    }

    /**
     * Cookie chỉ đi qua HTTPS, JavaScript không đọc được, không gửi kèm khi trang khác gọi tới.
     */
    private static ResponseCookie cookie(String value, Duration age) {
        return ResponseCookie.from(AdminGuard.COOKIE, value)
                .httpOnly(true).secure(true).sameSite("Strict").path("/").maxAge(age).build();
    }

    // ---------- Đưa lên app ----------

    /**
     * Ba bước: thay đổi đang chờ trong PR (và CI của nó), lần đưa lên gần nhất, và server đã chạy bản đó chưa.
     */
    @GetMapping("/status")
    Mono<ResponseEntity<String>> status() {
        return call(() -> {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("pending", github.openPull(properties.branch()).map(pull -> {
                Map<String, Object> pr = new LinkedHashMap<>();
                pr.put("number", pull.number());
                pr.put("url", pull.htmlUrl());
                pr.put("checks", github.checks(pull.head().sha()));
                pr.put("mergeable", pull.mergeable());
                pr.put("changes", github.pullCommits(pull.number()).stream().map(AdminController::readable).toList());
                return pr;
            }).orElse(null));
            body.put("published", github.lastMergedPull(properties.branch()).map(pull -> {
                Map<String, Object> merged = new LinkedHashMap<>();
                merged.put("number", pull.number());
                merged.put("url", pull.htmlUrl());
                merged.put("merged_at", pull.mergedAt());
                merged.put("live", properties.revision().isEmpty() ? null
                        : github.contains(properties.revision(), pull.mergeCommitSha()));
                return merged;
            }).orElse(null));
            return ok(body);
        });
    }

    /**
     * {@code content(T05): +1 từ — vinh qua trang admin} thành {@code T05: +1 từ · vinh}.
     */
    static String readable(String message) {
        Matcher m = ADMIN_COMMIT.matcher(message);
        return m.matches() ? m.group(1) + ": " + m.group(2) + " · " + m.group(3) : message;
    }

    /**
     * Đưa lên app: gộp PR khi CI đã xanh. Server tự deploy bản mới trong khoảng 10 phút.
     */
    @PostMapping("/publish")
    Mono<ResponseEntity<String>> publish(ServerWebExchange exchange) {
        String user = exchange.getAttribute(AdminGuard.USER_ATTRIBUTE);
        return call(() -> {
            GitHubClient.PullDetail pull = github.openPull(properties.branch()).orElse(null);
            if (pull == null) {
                return error(HttpStatus.CONFLICT, List.of("Không có thay đổi nào đang chờ đưa lên"));
            }
            String checks = github.checks(pull.head().sha());
            if (checks.equals("failure")) {
                alerts.publishFailed(pull.number(), "CI báo lỗi");
            }
            if (!checks.equals("success")) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("checks", checks);
                body.put("errors", List.of(checks.equals("failure")
                        ? "Bước kiểm tra tự động báo lỗi nên chưa đưa lên được. Xem PR #" + pull.number()
                        : "Bước kiểm tra tự động đang chạy, đợi một chút"));
                return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                        .body(JSON.writeValueAsString(body));
            }
            if (Boolean.FALSE.equals(pull.mergeable())) {
                alerts.publishFailed(pull.number(), "xung đột với main, cần sửa trên GitHub");
                return error(HttpStatus.CONFLICT,
                        List.of("PR #" + pull.number() + " đang xung đột với main, cần sửa trên GitHub"));
            }
            String sha;
            try {
                sha = github.merge(pull.number(), pull.head().sha(),
                        "content: đưa lên từ trang admin (#" + pull.number() + ")", properties.branch());
            } catch (GitHubClient.GitHubException e) {
                alerts.publishFailed(pull.number(), "GitHub không gộp được (HTTP " + e.status() + ")");
                throw e;
            }
            log.info("admin_publish user={} pr={} sha={}", user, pull.number(), sha);
            alerts.published(pull.number());
            return ok(Map.of("merge_sha", sha, "number", pull.number()));
        });
    }

    // ---------- Danh sách ----------

    /**
     * Mọi từ của mọi bộ, gọn, để tìm ngay trên trang.
     */
    @GetMapping("/index")
    Mono<ResponseEntity<String>> index() {
        return call(() -> ok(Map.of("decks", workspace.load().bundle().decks().stream().map(d -> Map.of(
                "code", d.deck().code(),
                "name", d.deck().name(),
                "words", d.words().stream().map(w -> List.of(w.uid(), w.term(),
                        w.meaning() == null ? "" : w.meaning())).toList())).toList())));
    }

    @GetMapping("/state")
    Mono<ResponseEntity<String>> state(ServerWebExchange exchange) {
        return call(() -> {
            ContentWorkspace.View view = workspace.load();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("sha", view.sha());
            body.put("pull_request", view.pullRequest().orElse(null));
            body.put("user", exchange.getAttribute(AdminGuard.USER_ATTRIBUTE));
            body.put("languages", view.bundle().languages());
            body.put("decks", view.bundle().decks().stream().map(AdminController::summary).toList());
            body.put("exams", view.bundle().exams().stream().map(e -> summary(e, view.examsSource())).toList());
            body.put("next_deck_code", nextCode(view, "T"));
            body.put("next_exam_code", nextCode(view, "E"));
            return ok(body);
        });
    }

    /**
     * Mã chưa từng dùng kế tiếp với chữ đầu {@code letter}, kể cả mã chỉ còn trong {@code content.lock}.
     */
    private static String nextCode(ContentWorkspace.View view, String letter) {
        Pattern code = Pattern.compile(letter + "([0-9]{2,3})");
        int max = view.lock().items().keySet().stream()
                .map(code::matcher)
                .filter(Matcher::matches)
                .mapToInt(m -> Integer.parseInt(m.group(1)))
                .max()
                .orElse(0);
        return letter + "%02d".formatted(max + 1);
    }

    private static Map<String, Object> summary(DeckFile file) {
        Map<String, Object> deck = new LinkedHashMap<>();
        deck.put("deck", file.deck());
        deck.put("words", file.words().size());
        deck.put("sample", file.source() != null && file.source().startsWith(SAMPLE));
        return deck;
    }

    private static Map<String, Object> summary(Exam exam, String source) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("code", exam.code());
        info.put("version", exam.version());
        info.put("exam_tag", exam.examTag());
        info.put("title", exam.title());
        info.put("part_label", exam.partLabel());
        info.put("duration_sec", exam.durationSec());
        info.put("description", exam.description());
        info.put("sort_order", exam.sortOrder());
        info.put("retired", exam.retired());
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("exam", info);
        summary.put("questions", exam.questions().size());
        summary.put("sample", source != null && source.startsWith(SAMPLE));
        return summary;
    }

    // ---------- Bộ từ ----------

    /**
     * Thân của yêu cầu lưu bộ: {@code sha} là commit trang đã đọc.
     */
    record SaveRequest(String sha, Deck deck, String source, List<Word> words) {
    }

    @GetMapping("/decks/{code}")
    Mono<ResponseEntity<String>> deck(@PathVariable String code) {
        return call(() -> {
            ContentWorkspace.View view = workspace.load();
            DeckFile file = find(view.bundle(), code);
            if (file == null) {
                return error(HttpStatus.NOT_FOUND, List.of("Không có bộ " + code));
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("sha", view.sha());
            body.put("deck", file);
            return ok(body);
        });
    }

    /**
     * CSV cùng mẫu cột với app, mở được bằng Excel.
     */
    @GetMapping(path = "/decks/{code}/csv", produces = "text/csv")
    Mono<ResponseEntity<String>> csv(@PathVariable String code) {
        return call(() -> {
            DeckFile file = find(workspace.load().bundle(), code);
            return file == null ? ResponseEntity.notFound().build() : csvFile(code, WordCsv.format(file.words()));
        });
    }

    /**
     * Xem trước một tệp CSV gộp vào bộ (bộ chưa có thì coi như rỗng, ngôn ngữ là {@code language}); chưa lưu gì.
     */
    @PostMapping(path = "/decks/{code}/csv/preview", consumes = MediaType.ALL_VALUE)
    Mono<ResponseEntity<String>> previewDeckCsv(@PathVariable String code, @RequestParam(required = false) String mode,
                                                @RequestParam(required = false) String language,
                                                @RequestBody String csv) {
        return call(() -> {
            ContentWorkspace.View view = workspace.load();
            DeckFile file = find(view.bundle(), code);
            String lang = file != null ? file.deck().language() : language == null ? "en" : language;
            CsvImport.Result<Word> result = CsvImport.words(csv, file == null ? List.of() : file.words(), lang,
                    CsvImport.Mode.of(mode));
            List<String> errors = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            if (file != null && result.errors().isEmpty() && !result.items().equals(file.words())) {
                dryRun(errors, warnings, () -> ContentEditor.save(view.bundle(), view.lock(),
                        new DeckFile(file.deck(), file.source(), result.items())).warnings());
            }
            return ok(preview(view.sha(), file != null, result, file == null ? List.of() : file.words(), errors,
                    warnings));
        });
    }

    /**
     * Gộp tệp CSV vào bộ đang có rồi lưu như một lần sửa.
     */
    @PostMapping(path = "/decks/{code}/csv/import", consumes = MediaType.ALL_VALUE)
    Mono<ResponseEntity<String>> importDeckCsv(@PathVariable String code, @RequestParam(required = false) String mode,
                                               @RequestParam String sha, @RequestBody String csv,
                                               ServerWebExchange exchange) {
        String user = exchange.getAttribute(AdminGuard.USER_ATTRIBUTE);
        return call(() -> {
            CsvImport.Mode how = CsvImport.Mode.of(mode);
            ContentWorkspace.Result saved = workspace.save(sha, view -> {
                DeckFile file = find(view.bundle(), code);
                if (file == null) {
                    throw new Missing("Chưa có bộ " + code + "; tạo và lưu bộ trước");
                }
                CsvImport.Result<Word> result = CsvImport.words(csv, file.words(), file.deck().language(), how);
                refuse(result, file.words());
                return new DeckFile(file.deck(), file.source(), result.items());
            }, user);
            log.info("admin_import user={} deck={} changes={} sha={}", user, code, saved.changes().size(),
                    saved.sha());
            return ok(saved(saved, "từ"));
        });
    }

    @PutMapping(path = "/decks/{code}", consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<String>> save(@PathVariable String code, @RequestBody String json, ServerWebExchange exchange) {
        String user = exchange.getAttribute(AdminGuard.USER_ATTRIBUTE);
        return call(() -> {
            SaveRequest request = JSON.readValue(json, SaveRequest.class);
            if (request.deck() == null || request.sha() == null || request.words() == null) {
                return error(HttpStatus.BAD_REQUEST, List.of("Thiếu sha, deck hoặc words"));
            }
            Deck deck = request.deck();
            Deck withCode = new Deck(code, deck.version(), blankToNull(deck.name()), blankToNull(deck.nameEn()),
                    blankToNull(deck.description()), deck.language(), blankToNull(deck.icon()), deck.level(),
                    deck.examTag(), deck.sortOrder(), Boolean.TRUE.equals(deck.retired()) ? Boolean.TRUE : null);
            List<Word> words = request.words().stream().map(AdminController::trimmed).toList();
            ContentWorkspace.Result result = workspace.save(
                    request.sha(), new DeckFile(withCode, blankToNull(request.source()), words), user);
            log.info("admin_save user={} deck={} changes={} sha={}", user, code, result.changes().size(),
                    result.sha());
            return ok(saved(result, "từ"));
        });
    }

    private static Word trimmed(Word w) {
        return new Word(blankToNull(w.uid()), blankToNull(w.term()), blankToNull(w.reading()), blankToNull(w.pos()),
                blankToNull(w.meaning()), blankToNull(w.example()), blankToNull(w.exampleTranslation()));
    }

    private static DeckFile find(ContentBundle bundle, String code) {
        return bundle.decks().stream().filter(d -> d.deck().code().equals(code)).findFirst().orElse(null);
    }

    // ---------- Đề thi ----------

    /**
     * Thân của yêu cầu lưu đề: {@code sha} là commit trang đã đọc; số câu được đánh lại khi lưu.
     */
    record ExamSaveRequest(String sha, Exam exam) {
    }

    @GetMapping("/exams")
    Mono<ResponseEntity<String>> exams() {
        return call(() -> {
            ContentWorkspace.View view = workspace.load();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("sha", view.sha());
            body.put("exams", view.bundle().exams().stream().map(e -> summary(e, view.examsSource())).toList());
            return ok(body);
        });
    }

    @GetMapping("/exams/{code}")
    Mono<ResponseEntity<String>> exam(@PathVariable String code) {
        return call(() -> {
            ContentWorkspace.View view = workspace.load();
            Exam exam = findExam(view.bundle(), code);
            if (exam == null) {
                return error(HttpStatus.NOT_FOUND, List.of("Không có đề " + code));
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("sha", view.sha());
            body.put("exam", exam);
            return ok(body);
        });
    }

    @GetMapping(path = "/exams/{code}/csv", produces = "text/csv")
    Mono<ResponseEntity<String>> examCsv(@PathVariable String code) {
        return call(() -> {
            Exam exam = findExam(workspace.load().bundle(), code);
            return exam == null ? ResponseEntity.notFound().build() : csvFile(code,
                    QuestionCsv.format(exam.questions()));
        });
    }

    @PostMapping(path = "/exams/{code}/csv/preview", consumes = MediaType.ALL_VALUE)
    Mono<ResponseEntity<String>> previewExamCsv(@PathVariable String code, @RequestParam(required = false) String mode,
                                                @RequestBody String csv) {
        return call(() -> {
            ContentWorkspace.View view = workspace.load();
            Exam exam = findExam(view.bundle(), code);
            CsvImport.Result<Question> result = CsvImport.questions(csv, exam == null ? List.of() : exam.questions(),
                    CsvImport.Mode.of(mode));
            List<String> errors = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            if (exam != null && result.errors().isEmpty() && !result.items().equals(exam.questions())) {
                // Có thể chỉ đổi thứ tự: vẫn thử lưu để thấy cảnh báo đổi số câu.
                dryRun(errors, warnings, () -> ContentEditor.saveExam(view.bundle(), view.lock(), view.examsSource(),
                        withQuestions(exam, result.items())).warnings());
            }
            return ok(preview(view.sha(), exam != null, result, exam == null ? List.of() : exam.questions(), errors,
                    warnings));
        });
    }

    @PostMapping(path = "/exams/{code}/csv/import", consumes = MediaType.ALL_VALUE)
    Mono<ResponseEntity<String>> importExamCsv(@PathVariable String code, @RequestParam(required = false) String mode,
                                               @RequestParam String sha, @RequestBody String csv,
                                               ServerWebExchange exchange) {
        String user = exchange.getAttribute(AdminGuard.USER_ATTRIBUTE);
        return call(() -> {
            CsvImport.Mode how = CsvImport.Mode.of(mode);
            ContentWorkspace.Result saved = workspace.saveExam(sha, view -> {
                Exam exam = findExam(view.bundle(), code);
                if (exam == null) {
                    throw new Missing("Chưa có đề " + code + "; tạo và lưu đề trước");
                }
                CsvImport.Result<Question> result = CsvImport.questions(csv, exam.questions(), how);
                refuse(result, exam.questions());
                return withQuestions(exam, result.items());
            }, user);
            log.info("admin_import user={} exam={} changes={} sha={}", user, code, saved.changes().size(),
                    saved.sha());
            return ok(saved(saved, "câu"));
        });
    }

    @PutMapping(path = "/exams/{code}", consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<String>> saveExam(@PathVariable String code, @RequestBody String json,
                                          ServerWebExchange exchange) {
        String user = exchange.getAttribute(AdminGuard.USER_ATTRIBUTE);
        return call(() -> {
            ExamSaveRequest request = JSON.readValue(json, ExamSaveRequest.class);
            if (request.exam() == null || request.sha() == null || request.exam().questions() == null) {
                return error(HttpStatus.BAD_REQUEST, List.of("Thiếu sha, exam hoặc questions"));
            }
            Exam e = request.exam();
            List<Question> questions = request.exam().questions().stream().map(AdminController::trimmed).toList();
            Exam edited = new Exam(code, e.version(), e.examTag(), blankToNull(e.title()), blankToNull(e.partLabel()),
                    e.durationSec(), blankToNull(e.description()), e.sortOrder(), questions,
                    Boolean.TRUE.equals(e.retired()) ? Boolean.TRUE : null);
            ContentWorkspace.Result result = workspace.saveExam(request.sha(), edited, user);
            log.info("admin_save user={} exam={} changes={} sha={}", user, code, result.changes().size(),
                    result.sha());
            return ok(saved(result, "câu"));
        });
    }

    private static Question trimmed(Question q) {
        List<String> options = q.options() == null ? null
                : q.options().stream().map(o -> o == null ? null : o.strip()).toList();
        return new Question(q.number(), blankToNull(q.passage()), blankToNull(q.question()), options,
                q.correctIndex(), blankToNull(q.explanation()), blankToNull(q.deckCode()), blankToNull(q.term()));
    }

    private static Exam withQuestions(Exam e, List<Question> questions) {
        return new Exam(e.code(), e.version(), e.examTag(), e.title(), e.partLabel(), e.durationSec(),
                e.description(), e.sortOrder(), questions, e.retired());
    }

    private static Exam findExam(ContentBundle bundle, String code) {
        return bundle.exams().stream().filter(e -> e.code().equals(code)).findFirst().orElse(null);
    }

    // ---------- Dùng chung ----------

    private static ResponseEntity<String> csvFile(String code, String csv) {
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(code + ".csv").build().toString())
                .body(csv);
    }

    /**
     * Thử lưu mà không ghi, để xem trước đủ lỗi của luật nội dung (độ dài, trùng từ, uid...).
     */
    private static void dryRun(List<String> errors, List<String> warnings, Callable<List<String>> save)
            throws Exception {
        try {
            warnings.addAll(save.call());
        } catch (ContentEditor.Rejected rejected) {
            rejected.errors().stream().filter(e -> !e.endsWith("không có gì thay đổi")).forEach(errors::add);
        }
    }

    private static <T> Map<String, Object> preview(String sha, boolean exists, CsvImport.Result<T> result,
                                                   List<T> current, List<String> errors, List<String> warnings) {
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("added", result.count('+'));
        counts.put("changed", result.count('~'));
        counts.put("removed", result.count('-'));
        // Mọi thứ còn lại sau khi nhập mà không đổi, kể cả thứ không có trong tệp (cách "thêm và sửa").
        counts.put("unchanged", result.items().size() - result.count('+') - result.count('~'));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sha", sha);
        body.put("exists", exists);
        // Đổi thứ tự câu mà không sửa câu nào vẫn là một thay đổi.
        body.put("changed", !result.items().equals(current));
        body.put("counts", counts);
        body.put("rows", result.rows().stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("line", r.line());
            row.put("kind", String.valueOf(r.kind()));
            row.put("item", r.item());
            row.put("before", r.before());
            return row;
        }).toList());
        body.put("row_errors", result.errors().stream().map(CsvImport.RowError::toString).toList());
        body.put("errors", errors);
        body.put("warnings", warnings);
        body.put("notes", result.notes());
        body.put("items", result.items());
        return body;
    }

    /**
     * Không lưu khi tệp có dòng lỗi hoặc không đổi gì (đổi thứ tự vẫn là đổi).
     */
    private static <T> void refuse(CsvImport.Result<T> result, List<T> current) {
        if (!result.errors().isEmpty()) {
            List<String> errors = new ArrayList<>(List.of("Tệp có dòng lỗi, chưa lưu gì. Sửa tệp rồi chọn lại."));
            result.errors().stream().map(CsvImport.RowError::toString).forEach(errors::add);
            throw new ContentEditor.Rejected(errors);
        }
        if (result.items().equals(current)) {
            throw new ContentEditor.Rejected(List.of("Tệp giống hệt nội dung hiện tại, không có gì để lưu"));
        }
    }

    /**
     * Không có bộ hoặc đề được hỏi tới: trả 404.
     */
    static final class Missing extends RuntimeException {
        Missing(String message) {
            super(message);
        }
    }

    /**
     * {@code unit}: "từ" hoặc "câu", cho dòng tóm tắt như "+1 ~2 từ".
     */
    private static Map<String, Object> saved(ContentWorkspace.Result result, String unit) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sha", result.sha());
        body.put("pull_request", result.pullRequest());
        body.put("version", result.version());
        body.put("summary", ContentWorkspace.summary(result.changes(), unit, ""));
        body.put("changes", result.changes().stream().map(ContentEditor.Change::toString).toList());
        body.put("warnings", result.warnings());
        return body;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static Mono<ResponseEntity<String>> call(Callable<ResponseEntity<String>> work) {
        return Mono.fromCallable(
                        () -> {
                            try {
                                return work.call();
                            } catch (ContentEditor.Rejected rejected) {
                                return error(HttpStatus.BAD_REQUEST, rejected.errors());
                            } catch (Missing missing) {
                                return error(HttpStatus.NOT_FOUND, List.of(missing.getMessage()));
                            } catch (ContentWorkspace.Stale stale) {
                                return error(HttpStatus.CONFLICT, List.of(stale.getMessage()));
                            } catch (GitHubClient.GitHubException github) {
                                log.warn("admin_github_error status={} {}", github.status(), github.getMessage());
                                return error(HttpStatus.BAD_GATEWAY, List.of(friendly(github)), github.getMessage());
                            } catch (tools.jackson.core.JacksonException invalid) {
                                log.info("admin_bad_json {}", invalid.getOriginalMessage());
                                return error(HttpStatus.BAD_REQUEST,
                                        List.of("Dữ liệu gửi lên không đúng dạng. Tải lại trang rồi thử lại."),
                                        invalid.getOriginalMessage());
                            } catch (IllegalArgumentException invalid) {
                                return error(HttpStatus.BAD_REQUEST, List.of(String.valueOf(invalid.getMessage())));
                            }
                        })
                .subscribeOn(Schedulers.boundedElastic());
    }

    private static String friendly(GitHubClient.GitHubException github) {
        return switch (github.status()) {
            case 0 -> "Không kết nối được GitHub. Thử lại sau ít phút.";
            case 401, 403 -> "Server chưa có quyền ghi lên GitHub (token hết hạn hoặc thiếu quyền). "
                    + "Báo người quản trị server.";
            case 409 -> "GitHub không gộp được vì nhánh vừa đổi. Tải lại trang rồi thử lại.";
            default -> "GitHub đang trục trặc (mã " + github.status() + "). Thử lại sau ít phút.";
        };
    }

    private static ResponseEntity<String> ok(Object body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(body));
    }

    private static ResponseEntity<String> error(HttpStatus status, List<String> errors) {
        return error(status, errors, null);
    }

    /**
     * {@code detail} là chi tiết kỹ thuật, trang chỉ hiện khi người dùng mở ra xem.
     */
    private static ResponseEntity<String> error(HttpStatus status, List<String> errors, String detail) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errors", errors);
        if (detail != null) {
            body.put("detail", detail);
        }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(body));
    }
}
