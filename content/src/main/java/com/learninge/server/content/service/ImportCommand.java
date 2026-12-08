package com.learninge.server.content.service;

import com.learninge.server.common.notify.DevNotifier;
import com.learninge.server.common.notify.DevNotifier.Channel;
import com.learninge.server.common.ops.OpsCommand;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;

/**
 * {@code --ops=import --dir=/content-data}. Có webhook thì báo nhóm dev khi server lên {@code content_version} mới
 * (kênh NOTIFY) hoặc khi nạp lỗi (kênh ALERT); nạp lại mà không đổi gì thì im.
 */
public final class ImportCommand implements OpsCommand {
    private static final Logger log = LoggerFactory.getLogger(ImportCommand.class);
    private static final int MAX_LISTED = 10;
    private static final int MAX_ERROR_LINES = 4;

    private final ContentImporter importer;
    private final DevNotifier notifier;

    public ImportCommand(ContentImporter importer, DevNotifier notifier) {
        this.importer = importer;
        this.notifier = notifier;
    }

    @Override
    public String name() {
        return "import";
    }

    @Override
    public void run(ApplicationArguments arguments) {
        Path directory = Path.of(OpsCommand.required(arguments, "dir"));
        ContentImporter.Result result;
        try {
            result = importer.importFrom(directory);
        } catch (RuntimeException e) {
            notifier.send(Channel.ALERT, "content.import_failed", failed(e));
            throw e;
        }
        log.info("content_version={} đã đổi: {}", result.contentVersion(), result.changed());
        if (!result.changed().isEmpty()) {
            notifier.send(Channel.NOTIFY, "content.version." + result.contentVersion(), loaded(result));
        }
    }

    static String loaded(ContentImporter.Result result) {
        List<String> changed = result.changed();
        String listed = String.join(", ", changed.subList(0, Math.min(changed.size(), MAX_LISTED)));
        if (changed.size() > MAX_LISTED) {
            listed += ", …";
        }
        return "Nội dung: server đã lên content_version " + result.contentVersion() + " (" + changed.size()
                + " bộ/đề đổi: " + listed + "). App tải về ở lần mở tới.";
    }

    /**
     * Chỉ lỗi kiểm nội dung mới kèm thông điệp; lỗi khác (MongoDB, đọc tệp) chỉ kèm tên lớp, vì thông điệp có thể chứa
     * địa chỉ, đường dẫn hay tài khoản kết nối.
     */
    static String failed(RuntimeException e) {
        String detail = e instanceof ContentImporter.Invalid
                ? String.valueOf(e.getMessage()).lines().limit(MAX_ERROR_LINES).collect(Collectors.joining("\n"))
                : e.getClass().getSimpleName() + ", xem log của lệnh nạp";
        return "Nội dung: nạp LỖI, server vẫn giữ bản cũ.\n" + detail;
    }
}
