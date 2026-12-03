package io.virtualapp.update;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Native, non-interactive formatting for the Markdown subset used in release notes. */
final class ReleaseNotesFormatter {
    private static final Pattern HEADING = Pattern.compile("^#{1,6}\\s+(.+?)(?:\\s+#+)?$");
    private static final Pattern BULLET = Pattern.compile("^[-*+]\\s+");
    private static final Pattern RULE = Pattern.compile("^(?:-{3,}|\\*{3,}|_{3,})$");
    private static final Pattern INLINE = Pattern.compile(
            "(\\*\\*|__)(.+?)\\1|`([^`]+)`|!?\\[([^\\]]+)\\]\\([^\\s)]+\\)");

    private ReleaseNotesFormatter() { }

    static CharSequence format(String source) {
        if (source == null || source.trim().isEmpty()) return "常规优化与体验改进。";
        SpannableStringBuilder out = new SpannableStringBuilder();
        boolean code = false;
        for (String raw : source.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String line = raw.trim();
            if (line.startsWith("```") || line.startsWith("~~~")) {
                code = !code;
                continue;
            }
            if (line.isEmpty() || (!code && RULE.matcher(line).matches())) {
                continue;
            }
            Matcher heading = HEADING.matcher(line);
            boolean isHeading = !code && heading.matches();
            if (out.length() > 0) out.append('\n');
            int start = out.length();
            if (isHeading) line = heading.group(1);
            if (code) {
                out.append(raw);
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                line = BULLET.matcher(line).replaceFirst("• ");
                appendInline(out, line);
                if (isHeading) {
                    out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new RelativeSizeSpan(1.08f), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
        return out.length() > 0 ? out : "常规优化与体验改进。";
    }

    private static void appendInline(SpannableStringBuilder out, String line) {
        Matcher match = INLINE.matcher(line);
        int cursor = 0;
        while (match.find()) {
            out.append(line, cursor, match.start());
            int start = out.length();
            if (match.group(2) != null) {
                out.append(match.group(2));
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (match.group(3) != null) {
                out.append(match.group(3));
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                // Release notes are text only: links retain their label, without embedded content.
                out.append(match.group(4));
            }
            cursor = match.end();
        }
        out.append(line, cursor, line.length());
    }
}
