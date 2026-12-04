package org.dromara.ivr.support;

import org.dromara.common.core.exception.ServiceException;

import java.util.LinkedHashSet;
import java.util.Set;

public final class IvrCallerNumbers {
    private IvrCallerNumbers() { }

    public static String normalizeList(String input) {
        if (input == null || input.isBlank()) return "";
        Set<String> numbers = new LinkedHashSet<>();
        for (String line : input.split("[\\r\\n,，;；]+")) {
            if (line.isBlank()) continue;
            String number = normalize(line);
            if (number == null) throw new ServiceException("来电号码须为 3 到 20 位数字，可包含国际前缀和分隔符");
            numbers.add(number);
        }
        return String.join("\n", numbers);
    }

    public static boolean matches(String normalizedList, String caller) {
        String number = normalize(caller);
        return number != null && normalizedList != null && normalizedList.lines().anyMatch(number::equals);
    }

    public static String normalize(String input) {
        if (input == null) return null;
        String number = input.strip().replaceAll("[ ()-]", "");
        if (!number.matches("\\+?[0-9]{3,20}")) return null;
        if (number.matches("(?:\\+86|0086)1[3-9][0-9]{9}")) {
            return number.substring(number.length() - 11);
        }
        return number;
    }
}
