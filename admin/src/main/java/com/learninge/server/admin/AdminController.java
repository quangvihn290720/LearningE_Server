package com.learninge.server.admin;

import com.learninge.server.content.domain.ContentBundle;
import com.learninge.server.content.domain.ContentBundle.Deck;
import com.learninge.server.content.domain.ContentBundle.DeckFile;
import com.learninge.server.content.domain.ContentBundle.Word;
import com.learninge.server.content.edit.ContentEditor;
import com.learninge.server.content.tool.DeckCsv;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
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
    static final JsonMapper JSON =
            JsonMapper.builder()
                    .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .build();

    private final ContentWorkspace workspace;

    public AdminController(ContentWorkspace workspace) {
        this.workspace = workspace;
    }

    /**
     * Thân của yêu cầu lưu: {@code sha} là commit trang đã đọc.
     */
    record SaveRequest(String sha, Deck deck, String source, List<Word> words) {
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
            return ok(body);
        });
    }

    private static Map<String, Object> summary(DeckFile file) {
        Map<String, Object> deck = new LinkedHashMap<>();
        deck.put("deck", file.deck());
        deck.put("words", file.words().size());
        deck.put("sample", file.source() != null && file.source().startsWith(SAMPLE));
        return deck;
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

    @GetMapping(path = "/decks/{code}/csv", produces = "text/csv")
    Mono<ResponseEntity<String>> csv(@PathVariable String code) {
        return call(() -> {
            DeckFile file = find(workspace.load().bundle(), code);
            if (file == null) {
                return ResponseEntity.notFound().build();
            }
            return ResponseEntity.ok()
                    .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            ContentDisposition.attachment().filename(code + ".csv").build().toString())
                    .body(DeckCsv.format(file.words()));
        });
    }

    /**
     * Đọc CSV thành danh sách từ để trang xem trước; chưa lưu gì.
     */
    @PostMapping(path = "/csv", consumes = MediaType.ALL_VALUE)
    Mono<ResponseEntity<String>> parseCsv(@RequestBody String csv) {
        return call(() -> ok(Map.of("words", DeckCsv.parse(csv))));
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
            Deck withCode = new Deck(code, deck.version(), deck.name(), deck.nameEn(), deck.description(),
                    deck.language(), deck.icon(), deck.level(), deck.examTag(), deck.sortOrder(),
                    Boolean.TRUE.equals(deck.retired()) ? Boolean.TRUE : null);
            List<Word> words = request.words().stream().map(AdminController::trimmed).toList();
            ContentWorkspace.Result result = workspace.save(
                    request.sha(), new DeckFile(withCode, blankToNull(request.source()), words), user);
            log.info("admin_save user={} deck={} changes={} sha={}", user, code, result.changes().size(),
                    result.sha());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("sha", result.sha());
            body.put("pull_request", result.pullRequest());
            body.put("version", result.version());
            body.put("changes", result.changes().stream().map(ContentEditor.Change::toString).toList());
            body.put("warnings", result.warnings());
            return ok(body);
        });
    }

    private static Word trimmed(Word w) {
        return new Word(blankToNull(w.uid()), blankToNull(w.term()), blankToNull(w.reading()), blankToNull(w.pos()),
                blankToNull(w.meaning()), blankToNull(w.example()), blankToNull(w.exampleTranslation()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static DeckFile find(ContentBundle bundle, String code) {
        return bundle.decks().stream().filter(d -> d.deck().code().equals(code)).findFirst().orElse(null);
    }

    private static Mono<ResponseEntity<String>> call(Callable<ResponseEntity<String>> work) {
        return Mono.fromCallable(
                        () -> {
                            try {
                                return work.call();
                            } catch (ContentEditor.Rejected rejected) {
                                return error(HttpStatus.BAD_REQUEST, rejected.errors());
                            } catch (ContentWorkspace.Stale stale) {
                                return error(HttpStatus.CONFLICT, List.of(stale.getMessage()));
                            } catch (GitHubClient.GitHubException github) {
                                log.warn("admin_github_error status={} {}", github.status(), github.getMessage());
                                return error(HttpStatus.BAD_GATEWAY, List.of(github.getMessage()));
                            } catch (IllegalArgumentException | tools.jackson.core.JacksonException invalid) {
                                return error(HttpStatus.BAD_REQUEST, List.of(String.valueOf(invalid.getMessage())));
                            }
                        })
                .subscribeOn(Schedulers.boundedElastic());
    }

    private static ResponseEntity<String> ok(Object body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(body));
    }

    private static ResponseEntity<String> error(HttpStatus status, List<String> errors) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(Map.of("errors", errors)));
    }
}
