package com.learninge.server.admin;

import com.learninge.server.content.domain.ContentBundle;
import com.learninge.server.content.domain.ContentBundle.DeckFile;
import com.learninge.server.content.domain.ContentLock;
import com.learninge.server.content.edit.ContentEditor;
import com.learninge.server.content.service.ContentReader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Nội dung học như trên GitHub. Mọi lần lưu dồn vào một nhánh và một PR, nên hai lần lưu không xung đột
 * {@code content.lock}; nhánh chỉ được dùng tiếp khi PR của nó còn mở.
 */
public class ContentWorkspace {
    static final String DIRECTORY = "content-data";
    private static final String LOCK = "content.lock";

    private final GitHubClient github;
    private final AdminProperties properties;
    /**
     * Nội dung ở một commit không bao giờ đổi, nên giữ lại bản đọc gần nhất.
     */
    private volatile Parsed last;

    private record Parsed(String sha, ContentBundle bundle, ContentLock lock) {
    }

    public ContentWorkspace(GitHubClient github, AdminProperties properties) {
        this.github = github;
        this.properties = properties;
    }

    /**
     * Nội dung đang sửa: trên nhánh admin nếu PR còn mở, không thì trên nhánh chính.
     *
     * @param sha         commit đã đọc; lưu phải kèm mã này
     * @param pullRequest PR đang mở, nếu có
     */
    public record View(String sha, boolean onAdminBranch, Optional<String> pullRequest, ContentBundle bundle,
                       ContentLock lock) {
    }

    /**
     * Kết quả một lần lưu.
     */
    public record Result(String sha, String pullRequest, List<ContentEditor.Change> changes, List<String> warnings,
                         int version) {
    }

    /**
     * Có người lưu trước kể từ lúc trang đọc nội dung.
     */
    public static final class Stale extends RuntimeException {
        Stale() {
            super("Nội dung vừa được người khác lưu. Tải lại trang rồi sửa tiếp.");
        }
    }

    public View load() {
        Optional<String> adminHead = github.branchHead(properties.branch());
        Optional<String> pull = adminHead.flatMap(h -> github.openPullRequest(properties.branch()));
        String sha = pull.isPresent()
                ? adminHead.orElseThrow()
                : github.branchHead(properties.baseBranch())
                        .orElseThrow(() -> new GitHubClient.GitHubException(404, "Không có nhánh "
                                + properties.baseBranch()));
        Parsed parsed = last;
        if (parsed == null || !parsed.sha().equals(sha)) {
            Map<String, String> files = github.files(sha, DIRECTORY);
            parsed = new Parsed(sha, parse(files), ContentLock.parse(files.getOrDefault(LOCK, "")));
            last = parsed;
        }
        return new View(sha, pull.isPresent(), pull, parsed.bundle(), parsed.lock());
    }

    /**
     * Ghi bộ đã sửa thành một commit trên nhánh admin và mở PR nếu chưa có.
     */
    public synchronized Result save(String expectedSha, DeckFile edited, String user) {
        View view = load();
        if (!view.sha().equals(expectedSha)) {
            throw new Stale();
        }
        ContentEditor.Saved saved = ContentEditor.save(view.bundle(), view.lock(), edited);
        String code = saved.deck().deck().code();
        Map<String, String> files = new LinkedHashMap<>();
        files.put(DIRECTORY + "/decks/" + code + ".json", saved.deckJson());
        files.put(DIRECTORY + "/" + LOCK, saved.lockText());
        String summary = summary(saved.changes());
        String message = "content(" + code + "): " + summary + " — " + user + " qua trang admin";
        // Nhánh cũ mà PR đã đóng thì bắt đầu lại từ nhánh chính.
        String sha = github.commit(properties.branch(), view.sha(), files, message, !view.onAdminBranch());
        String pull = view.pullRequest().orElseGet(() -> github.createPullRequest(
                properties.branch(), properties.baseBranch(), "content: sửa từ trang admin",
                "Mỗi lần lưu trên trang admin là một commit ở nhánh này. Merge thì tự deploy nạp nội dung mới."
                        + " Lưu tiếp sẽ thêm commit vào PR này."));
        return new Result(sha, pull, saved.changes(), saved.warnings(), saved.deck().deck().version());
    }

    static String summary(List<ContentEditor.Change> changes) {
        Map<Character, Long> counts = changes.stream()
                .collect(Collectors.groupingBy(ContentEditor.Change::kind, Collectors.counting()));
        String words = Stream.of('+', '~', '-')
                .filter(counts::containsKey)
                .map(k -> k + "" + counts.get(k))
                .collect(Collectors.joining(" "));
        return words.isEmpty() ? "sửa thông tin bộ" : words + " từ";
    }

    /**
     * {@link ContentReader} đọc thư mục, nên chép tạm ra đĩa.
     */
    static ContentBundle parse(Map<String, String> files) {
        Path directory = null;
        try {
            directory = Files.createTempDirectory("learninge-admin");
            Files.createDirectories(directory.resolve("decks"));
            for (Map.Entry<String, String> file : files.entrySet()) {
                Path path = directory.resolve(file.getKey()).normalize();
                if (!path.startsWith(directory)) {
                    throw new IllegalArgumentException("Đường dẫn lạ: " + file.getKey());
                }
                Files.createDirectories(path.getParent());
                Files.writeString(path, file.getValue());
            }
            return ContentReader.read(directory);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            delete(directory);
        }
    }

    private static void delete(Path directory) {
        if (directory == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ignored) {
            // Thư mục tạm; hệ điều hành dọn sau.
        }
    }
}
