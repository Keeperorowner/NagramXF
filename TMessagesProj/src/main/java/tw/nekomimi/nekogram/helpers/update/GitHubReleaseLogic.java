package tw.nekomimi.nekogram.helpers.update;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure helpers of {@link GitHubReleaseUpdater}: no Android dependencies, covered by unit tests.
 */
public final class GitHubReleaseLogic {

    public static final String SHA256SUMS = "SHA256SUMS";

    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9-]+/[A-Za-z0-9._-]+");
    private static final Pattern VERSION_CODE_LINE = Pattern.compile("(?m)^versionCode[ \\t]+(\\d+)[ \\t]*\\r?$");
    private static final Pattern SUMS_LINE = Pattern.compile("^([0-9a-fA-F]{64}) [ *](.+)$");
    private static final String[] KNOWN_ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"};

    private GitHubReleaseLogic() {
    }

    /**
     * {@code owner/repo} as accepted by the GitHub REST API path; {@code .} and {@code ..} are rejected.
     */
    public static boolean isValidRepo(String repo) {
        if (repo == null || !REPO.matcher(repo).matches()) {
            return false;
        }
        String name = repo.substring(repo.indexOf('/') + 1);
        return !name.equals(".") && !name.equals("..");
    }

    /**
     * Extracts the version code from a line {@code versionCode N} of the release notes.
     *
     * @return the version code, or null when there is no such line, the number is out of range, or the notes declare
     * several different version codes
     */
    public static Long parseReleaseVersionCode(String body) {
        if (body == null) {
            return null;
        }
        Matcher m = VERSION_CODE_LINE.matcher(body);
        Long result = null;
        while (m.find()) {
            long code;
            try {
                code = Long.parseLong(m.group(1));
            } catch (NumberFormatException e) {
                return null;
            }
            if (code <= 0 || code > Integer.MAX_VALUE) {
                return null;
            }
            if (result != null && result != code) {
                return null;
            }
            result = code;
        }
        return result;
    }

    /**
     * The release decision is made on the version code only: release tags are free-form.
     */
    public static boolean isNewer(long installedVersionCode, Long releaseVersionCode) {
        return releaseVersionCode != null && releaseVersionCode > installedVersionCode;
    }

    public static final class ApkChoice {
        public final String name;
        public final boolean ambiguous;

        private ApkChoice(String name, boolean ambiguous) {
            this.name = name;
            this.ambiguous = ambiguous;
        }

        static final ApkChoice NONE = new ApkChoice(null, false);
        static final ApkChoice AMBIGUOUS = new ApkChoice(null, true);
    }

    /**
     * Picks the APK asset for this device among the APKs whose name contains {@code filter} (case-insensitive; empty
     * or null keeps all APKs):
     * <ol>
     *     <li>the APK for the primary ABI of the device;</li>
     *     <li>else an APK named "universal";</li>
     *     <li>else the APK for the next supported ABI, in the device preference order;</li>
     *     <li>else, only when a filter is set, the single APK left by the filter.</li>
     * </ol>
     * Several APKs matching the same step make the choice ambiguous instead of guessing.
     */
    public static ApkChoice selectApkAsset(List<String> names, String[] supportedAbis, String filter) {
        if (names == null) {
            return ApkChoice.NONE;
        }
        String needle = filter == null ? "" : filter.toLowerCase(Locale.ROOT);
        ArrayList<String> apks = new ArrayList<>();
        for (String name : names) {
            if (name == null) {
                continue;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".apk") && lower.contains(needle)) {
                apks.add(name);
            }
        }
        // The primary ABI first, then a universal APK (it includes the primary ABI), then the other supported ABIs.
        if (supportedAbis != null && supportedAbis.length > 0 && supportedAbis[0] != null && !supportedAbis[0].isEmpty()) {
            ApkChoice choice = single(apks, supportedAbis[0]);
            if (choice != ApkChoice.NONE) {
                return choice;
            }
        }
        // An APK named after an ABI is not universal, even if "universal" is part of its name.
        ArrayList<String> abiFree = new ArrayList<>();
        for (String apk : apks) {
            if (!mentionsAnyKnownAbi(apk)) {
                abiFree.add(apk);
            }
        }
        ApkChoice universal = single(abiFree, "universal");
        if (universal != ApkChoice.NONE) {
            return universal;
        }
        if (supportedAbis != null) {
            for (int i = 1; i < supportedAbis.length; i++) {
                String abi = supportedAbis[i];
                if (abi == null || abi.isEmpty()) {
                    continue;
                }
                ApkChoice choice = single(apks, abi);
                if (choice != ApkChoice.NONE) {
                    return choice;
                }
            }
        }
        if (!needle.isEmpty() && apks.size() == 1 && !mentionsAnyKnownAbi(apks.get(0))) {
            return new ApkChoice(apks.get(0), false);
        }
        return apks.size() > 1 && needle.isEmpty() && noneMentionsAbi(apks) ? ApkChoice.AMBIGUOUS : ApkChoice.NONE;
    }

    private static ApkChoice single(List<String> apks, String token) {
        String found = null;
        for (String apk : apks) {
            if (containsToken(apk, token)) {
                if (found != null) {
                    return ApkChoice.AMBIGUOUS;
                }
                found = apk;
            }
        }
        return found == null ? ApkChoice.NONE : new ApkChoice(found, false);
    }

    private static boolean noneMentionsAbi(List<String> apks) {
        for (String apk : apks) {
            if (mentionsAnyKnownAbi(apk)) {
                return false;
            }
        }
        return true;
    }

    private static boolean mentionsAnyKnownAbi(String name) {
        for (String abi : KNOWN_ABIS) {
            if (containsToken(name, abi)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whole-token match, so that "x86" does not match inside "x86_64".
     */
    static boolean containsToken(String name, String token) {
        String lower = name.toLowerCase(Locale.ROOT);
        String needle = token.toLowerCase(Locale.ROOT);
        int from = 0;
        while (true) {
            int i = lower.indexOf(needle, from);
            if (i < 0) {
                return false;
            }
            int end = i + needle.length();
            boolean leftOk = i == 0 || !isTokenChar(lower.charAt(i - 1));
            boolean rightOk = end == lower.length() || !isTokenChar(lower.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            from = i + 1;
        }
    }

    private static boolean isTokenChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /**
     * Finds the digest of {@code fileName} in {@code sha256sum} output ({@code <64 hex><space><space|*><name>} per
     * line; malformed lines are skipped).
     *
     * @return the lowercase hex digest, or null when the file is not listed
     * @throws IllegalArgumentException when the file is listed with different digests
     */
    public static String findSha256(String sums, String fileName) {
        if (sums == null || fileName == null) {
            return null;
        }
        String result = null;
        for (String raw : sums.split("\n")) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            Matcher m = SUMS_LINE.matcher(line);
            if (!m.matches()) {
                continue;
            }
            String name = m.group(2);
            if (name.startsWith("./")) {
                name = name.substring(2);
            }
            if (!name.equals(fileName)) {
                continue;
            }
            String digest = m.group(1).toLowerCase(Locale.ROOT);
            if (result != null && !result.equals(digest)) {
                throw new IllegalArgumentException("conflicting SHA256SUMS entries for " + fileName);
            }
            result = digest;
        }
        return result;
    }

    public static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xf, 16));
            sb.append(Character.forDigit(b & 0xf, 16));
        }
        return sb.toString();
    }

    public static boolean digestMatches(String expectedHex, byte[] actual) {
        if (expectedHex == null || actual == null || expectedHex.length() != actual.length * 2) {
            return false;
        }
        String actualHex = toHex(actual);
        String expected = expectedHex.toLowerCase(Locale.ROOT);
        int diff = 0;
        for (int i = 0; i < expected.length(); i++) {
            diff |= expected.charAt(i) ^ actualHex.charAt(i);
        }
        return diff == 0;
    }
}
