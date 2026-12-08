package com.learninge.server.content.edit;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Đọc/ghi CSV (RFC 4180) như Excel và Google Sheets: bỏ BOM, nhận dấu phẩy, chấm phẩy (Excel máy Việt) hoặc tab,
 * nhớ số dòng của mỗi bản ghi để báo lỗi đúng dòng.
 */
public final class CsvText {
    static final String BOM = "﻿";
    /**
     * Ô bắt đầu bằng các ký tự này bị Excel coi là công thức; khi ghi thì thêm {@code '} đằng trước.
     */
    private static final String FORMULA_START = "=+-@\t\r";
    /**
     * Dòng đầu {@code sep=;} mà Excel tự hiểu.
     */
    private static final Pattern SEP = Pattern.compile("sep=(\\\\t|[,;\t|])[ ]*(\n|$)", Pattern.CASE_INSENSITIVE);
    /**
     * Thứ tự ưu tiên khi hai dấu ngang nhau.
     */
    private static final char[] CANDIDATES = {';', '\t', ','};
    private static final int EVEN_ROWS = 10;

    private CsvText() {
    }

    /**
     * Một bản ghi và số dòng bắt đầu của nó trong tệp (dòng đầu là 1).
     */
    public record Row(int line, List<String> cells) {
        public boolean isBlank() {
            return cells.stream().allMatch(String::isBlank);
        }

        public String cell(int index) {
            return index >= 0 && index < cells.size() ? cells.get(index).strip() : "";
        }
    }

    /**
     * Mọi bản ghi không trống, ô đã bỏ dấu {@code '} chống công thức (xem {@link #escape}). Nhận dòng đầu
     * {@code sep=;} của Excel; không có thì đoán dấu ngăn cách (xem {@link #delimiter}).
     */
    public static List<Row> read(String text) {
        String content = text.startsWith(BOM) ? text.substring(1) : text;
        // Vài công cụ cũ chỉ dùng CR để xuống dòng.
        content = content.replace("\r\n", "\n").replace('\r', '\n');
        char delimiter;
        Matcher sep = SEP.matcher(content);
        if (sep.lookingAt()) {
            delimiter = sep.group(1).equals("\\t") ? '\t' : sep.group(1).charAt(0);
            // Giữ một dòng trống để số dòng báo lỗi vẫn đúng.
            content = "\n" + content.substring(sep.end());
        } else {
            delimiter = delimiter(content);
        }
        List<Row> rows = new ArrayList<>();
        for (Row row : split(content, delimiter)) {
            if (!row.isBlank()) {
                rows.add(new Row(row.line(), row.cells().stream().map(CsvText::unescape).toList()));
            }
        }
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Tệp CSV không có dòng nào");
        }
        return rows;
    }

    /**
     * Dấu xuất hiện nhiều nhất ngoài dấu nháy ở bản ghi đầu. Bằng nhau thì chọn dấu cho số ô đều nhau ở các dòng đầu;
     * vẫn bằng thì ưu tiên chấm phẩy (Excel máy Việt), rồi tab, rồi phẩy. Không có dấu nào thì là phẩy.
     */
    static char delimiter(String content) {
        String first = firstRecord(content);
        char best = ',';
        long bestCount = 0;
        boolean bestEven = false;
        for (char candidate : CANDIDATES) {
            long count = countOutsideQuotes(first, candidate);
            if (count == 0 || count < bestCount) {
                continue;
            }
            boolean even = evenCells(content, candidate);
            if (count > bestCount || even && !bestEven) {
                best = candidate;
                bestCount = count;
                bestEven = even;
            }
        }
        return best;
    }

    private static String firstRecord(String content) {
        String text = content.stripLeading();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == '\n' && !quoted) {
                return text.substring(0, i);
            }
        }
        return text;
    }

    private static long countOutsideQuotes(String record, char wanted) {
        long count = 0;
        boolean quoted = false;
        for (int i = 0; i < record.length(); i++) {
            char c = record.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == wanted && !quoted) {
                count++;
            }
        }
        return count;
    }

    /**
     * Các bản ghi ở vài dòng đầu có cùng số ô khi tách bằng {@code delimiter}.
     */
    private static boolean evenCells(String content, char delimiter) {
        try {
            return split(content, delimiter).stream()
                    .filter(r -> !r.isBlank())
                    .limit(EVEN_ROWS)
                    .map(r -> r.cells().size())
                    .distinct()
                    .count() == 1;
        } catch (IllegalArgumentException unclosedQuote) {
            return false;
        }
    }

    /**
     * Tách bản ghi theo {@code delimiter}; giữ cả bản ghi trống.
     */
    public static List<Row> split(String content, char delimiter) {
        List<Row> rows = new ArrayList<>();
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        int line = 1;
        int rowLine = 1;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '\n') {
                line++;
            }
            if (quoted) {
                if (c != '"') {
                    cell.append(c);
                } else if (i + 1 < content.length() && content.charAt(i + 1) == '"') {
                    cell.append(c);
                    i++;
                } else {
                    quoted = false;
                }
            } else if (c == '"' && cell.isEmpty()) {
                quoted = true;
            } else if (c == delimiter) {
                cells.add(take(cell));
            } else if (c == '\n') {
                cells.add(take(cell));
                rows.add(new Row(rowLine, cells));
                cells = new ArrayList<>();
                rowLine = line;
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("Dòng " + rowLine + " thiếu dấu nháy đóng \"");
        }
        if (!cell.isEmpty() || !cells.isEmpty()) {
            cells.add(take(cell));
            rows.add(new Row(rowLine, cells));
        }
        return rows;
    }

    /**
     * Tên cột đã chuẩn hóa: dạng NFC, chữ thường, khoảng trắng và gạch ngang thành gạch dưới.
     */
    static String columnName(String header) {
        return Normalizer.normalize(header.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\s-]+", "_");
    }

    /**
     * Một dòng CSV ngăn bằng dấu phẩy, kết thúc bằng CRLF như Excel; ô trông như công thức được {@link #escape}.
     */
    static String line(List<String> cells) {
        return String.join(",", cells.stream().map(CsvText::escape).map(CsvText::quote).toList()) + "\r\n";
    }

    /**
     * Thêm {@code '} trước ô bắt đầu bằng {@code = + - @}, tab hoặc CR, để Excel không chạy nó như công thức.
     */
    public static String escape(String value) {
        return value != null && !value.isEmpty() && FORMULA_START.indexOf(value.charAt(0)) >= 0 ? "'" + value
                : value;
    }

    /**
     * Bỏ một dấu {@code '} do {@link #escape} thêm vào.
     */
    public static String unescape(String cell) {
        String value = cell.stripLeading();
        return value.length() > 1 && value.charAt(0) == '\'' && FORMULA_START.indexOf(value.charAt(1)) >= 0
                ? value.substring(1) : cell;
    }

    private static String quote(String value) {
        if (value == null) {
            return "";
        }
        boolean plain = value.chars().noneMatch(c -> c == ',' || c == ';' || c == '\t' || c == '"' || c == '\n'
                || c == '\r') && value.equals(value.strip());
        return plain ? value : '"' + value.replace("\"", "\"\"") + '"';
    }

    private static String take(StringBuilder cell) {
        String value = cell.toString();
        cell.setLength(0);
        return value;
    }
}
