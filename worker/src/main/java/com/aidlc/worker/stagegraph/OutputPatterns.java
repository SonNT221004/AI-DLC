package com.aidlc.worker.stagegraph;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Output khai báo trong stage graph có thể là mẫu: {@code **} khớp mọi ký tự (kể cả {@code /}),
 * {@code *} khớp mọi ký tự trừ {@code /}. Output mẫu là tùy chọn (agent ghi 0..n file khớp);
 * output không phải mẫu là bắt buộc.
 */
public final class OutputPatterns {

    private OutputPatterns() {
    }

    public static boolean isPattern(String output) {
        return output.contains("*");
    }

    public static boolean matches(String pattern, String path) {
        if (!isPattern(pattern)) {
            return pattern.equals(path);
        }
        return toRegex(pattern).matcher(path).matches();
    }

    public static boolean matchesAny(List<String> outputs, String path) {
        return outputs.stream().anyMatch(o -> matches(o, path));
    }

    static Pattern toRegex(String glob) {
        StringBuilder re = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                    re.append(".*");
                    i++;
                } else {
                    re.append("[^/]*");
                }
            } else {
                re.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(re.toString());
    }
}
