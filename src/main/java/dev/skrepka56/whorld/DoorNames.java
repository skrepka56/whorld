package dev.skrepka56.whorld;

import java.text.Normalizer;

final class DoorNames {
    private DoorNames() {}

    static String key(String customName) {
        if (customName == null) return "";
        String name = Normalizer.normalize(customName.strip(), Normalizer.Form.NFC);
        if (name.equalsIgnoreCase("дверь") || name.equalsIgnoreCase("door") || name.isBlank()) return "";
        if (name.length() > 256 || name.codePoints().anyMatch(Character::isISOControl)) return "";
        return name;
    }
}
