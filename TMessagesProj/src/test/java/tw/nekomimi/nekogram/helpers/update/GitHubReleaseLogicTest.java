package tw.nekomimi.nekogram.helpers.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class GitHubReleaseLogicTest {
    private static final String HASH_A = "f4ed4ca06e27c04c548ae1647e368d065d64e5f5e9e59787b73c2fb8aa6c935e";
    private static final String HASH_B = "0123456789ABCDEF0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String[] ARM64_DEVICE = {"arm64-v8a", "armeabi-v7a", "armeabi"};

    @Test
    public void validatesRepository() {
        assertTrue(GitHubReleaseLogic.isValidRepo("Keeperorowner/NagramXF"));
        assertTrue(GitHubReleaseLogic.isValidRepo("some-user/my.repo_name-2"));
        assertFalse(GitHubReleaseLogic.isValidRepo(""));
        assertFalse(GitHubReleaseLogic.isValidRepo(null));
        assertFalse(GitHubReleaseLogic.isValidRepo("NagramXF"));
        assertFalse(GitHubReleaseLogic.isValidRepo("owner/.."));
        assertFalse(GitHubReleaseLogic.isValidRepo("owner/."));
        assertFalse(GitHubReleaseLogic.isValidRepo("owner/repo/releases"));
        assertFalse(GitHubReleaseLogic.isValidRepo("owner/repo?x=1"));
        assertFalse(GitHubReleaseLogic.isValidRepo("https://github.com/owner/repo"));
    }

    @Test
    public void newerOnlyByVersionCode() {
        assertTrue(GitHubReleaseLogic.isNewer(1255, 1256L));
        assertFalse(GitHubReleaseLogic.isNewer(1255, 1255L));
        assertFalse(GitHubReleaseLogic.isNewer(1255, 1200L));
        assertFalse(GitHubReleaseLogic.isNewer(1255, null));
    }

    @Test
    public void parsesVersionCodeLineFromReleaseNotes() {
        String body = "Telegram 13.4.4 (7407)\r\nSome notes\r\nversionCode 100116\r\n";
        assertEquals(Long.valueOf(100116L), GitHubReleaseLogic.parseReleaseVersionCode(body));
        assertEquals(Long.valueOf(1256L), GitHubReleaseLogic.parseReleaseVersionCode("versionCode 1256"));
        assertEquals(Long.valueOf(1256L), GitHubReleaseLogic.parseReleaseVersionCode("versionCode 1256\nversionCode 1256"));
    }

    @Test
    public void missingMalformedOrConflictingVersionCodeIsNull() {
        assertNull(GitHubReleaseLogic.parseReleaseVersionCode(null));
        assertNull(GitHubReleaseLogic.parseReleaseVersionCode("Telegram 13.4.4 (7407)"));
        assertNull(GitHubReleaseLogic.parseReleaseVersionCode("see versionCode 100116 below"));
        assertNull(GitHubReleaseLogic.parseReleaseVersionCode("versionCode abc"));
        assertNull(GitHubReleaseLogic.parseReleaseVersionCode("versionCode 0"));
        assertNull(GitHubReleaseLogic.parseReleaseVersionCode("versionCode 9999999999"));
        assertNull(GitHubReleaseLogic.parseReleaseVersionCode("versionCode 1258\nversionCode 10000000000"));
        assertNull(GitHubReleaseLogic.parseReleaseVersionCode("versionCode 99999999999999999999"));
        assertNull(GitHubReleaseLogic.parseReleaseVersionCode("versionCode 1256\nversionCode 1257"));
    }

    @Test
    public void findsSha256InTextAndBinaryMode() {
        String text = HASH_A + "  NagramXF-13.4.4-g85f9b4-100116-arm64-v8a.apk\r\n"
                + HASH_B + " *other file.apk\n"
                + "# comment\n"
                + "\n"
                + "nothex  broken.apk\n"
                + HASH_A + "  ./prefixed.apk\n";
        assertEquals(HASH_A, GitHubReleaseLogic.findSha256(text, "NagramXF-13.4.4-g85f9b4-100116-arm64-v8a.apk"));
        assertEquals(HASH_B.toLowerCase(), GitHubReleaseLogic.findSha256(text, "other file.apk"));
        assertEquals(HASH_A, GitHubReleaseLogic.findSha256(text, "prefixed.apk"));
        assertNull(GitHubReleaseLogic.findSha256(text, "broken.apk"));
        assertNull(GitHubReleaseLogic.findSha256(text, "missing.apk"));
        assertNull(GitHubReleaseLogic.findSha256(null, "missing.apk"));
        assertNull(GitHubReleaseLogic.findSha256("", "missing.apk"));
    }

    @Test
    public void sameDigestListedTwiceIsAccepted() {
        assertEquals(HASH_A, GitHubReleaseLogic.findSha256(HASH_A + "  a.apk\n" + HASH_A.toUpperCase() + " *a.apk\n", "a.apk"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void conflictingDigestsAreRejected() {
        GitHubReleaseLogic.findSha256(HASH_A + "  a.apk\n" + HASH_B + "  a.apk\n", "a.apk");
    }

    @Test
    public void digestComparison() throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest("hello".getBytes(StandardCharsets.UTF_8));
        String hex = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";
        assertEquals(hex, GitHubReleaseLogic.toHex(digest));
        assertTrue(GitHubReleaseLogic.digestMatches(hex, digest));
        assertTrue(GitHubReleaseLogic.digestMatches(hex.toUpperCase(), digest));
        assertFalse(GitHubReleaseLogic.digestMatches(HASH_A, digest));
        assertFalse(GitHubReleaseLogic.digestMatches(hex.substring(2), digest));
        assertFalse(GitHubReleaseLogic.digestMatches(null, digest));
    }

    private static String select(List<String> names, String[] abis, String filter) {
        GitHubReleaseLogic.ApkChoice choice = GitHubReleaseLogic.selectApkAsset(names, abis, filter);
        return choice.ambiguous ? "AMBIGUOUS" : choice.name;
    }

    @Test
    public void selectsApkForPreferredAbi() {
        String arm64 = "NagramXF-13.4.4-g85f9b4-100116-arm64-v8a.apk";
        String v7a = "NagramXF-13.4.4-g85f9b4-100116-armeabi-v7a.apk";
        String x86 = "NagramXF-13.4.4-g85f9b4-100116-x86.apk";
        String x8664 = "NagramXF-13.4.4-g85f9b4-100116-x86_64.apk";
        List<String> names = Arrays.asList("SHA256SUMS", v7a, x86, x8664, arm64);
        assertEquals(arm64, select(names, ARM64_DEVICE, ""));
        assertEquals(v7a, select(names, new String[]{"armeabi-v7a", "armeabi"}, null));
        assertEquals(x8664, select(names, new String[]{"x86_64", "x86"}, ""));
        assertEquals(x86, select(names, new String[]{"x86"}, ""));
    }

    @Test
    public void splitApkNamesWithFlavorFilter() {
        // Names produced by the non-canary build: NagramXF-v<name>(<code>)-<flavor>-<abi>.apk, with GitHub replacing
        // the parentheses by dots on upload.
        String normalArm64 = "NagramXF-v13.4.4-abc1234.1255.-normal-arm64-v8a.apk";
        String normalUniversal = "NagramXF-v13.4.4-abc1234.1255.-normal-universal.apk";
        String pluginArm64 = "NagramXF-v13.4.4-abc1234.1255.-plugin-arm64-v8a.apk";
        List<String> both = Arrays.asList(normalArm64, normalUniversal, pluginArm64, "SHA256SUMS");
        assertEquals(normalArm64, select(both, ARM64_DEVICE, "-normal-"));
        assertEquals(pluginArm64, select(both, ARM64_DEVICE, "-PLUGIN-"));
        assertEquals(normalUniversal, select(both, new String[]{"x86_64"}, "-normal-"));
        // Both flavors and no filter: refuse to guess.
        assertEquals("AMBIGUOUS", select(both, ARM64_DEVICE, ""));
        // Only the other flavor published: no update.
        assertNull(select(Collections.singletonList(pluginArm64), ARM64_DEVICE, "-normal-"));
    }

    @Test
    public void canaryApkNamesNeedAFilter() {
        String lite = "NagramXF-v13.4.4-abc1234.1255.-lite.apk";
        String full = "NagramXF-v13.4.4-abc1234.1255.-full.apk";
        List<String> both = Arrays.asList(lite, full, "SHA256SUMS");
        assertEquals(lite, select(both, ARM64_DEVICE, "-lite"));
        assertEquals(full, select(both, ARM64_DEVICE, "-full"));
        assertEquals("AMBIGUOUS", select(both, ARM64_DEVICE, ""));
        // A single flavor-neutral APK is not taken without a filter, it could be another flavor.
        assertNull(select(Collections.singletonList(full), ARM64_DEVICE, ""));
        // Only the other flavor published: no update.
        assertNull(select(Collections.singletonList(full), ARM64_DEVICE, "-lite"));
    }

    @Test
    public void prefersUniversalOverSecondaryAbi() {
        assertEquals("app-universal.apk", select(
                Arrays.asList("app-armeabi-v7a.apk", "app-universal.apk"), ARM64_DEVICE, ""));
        assertEquals("universal-client-x86.apk", select(
                Arrays.asList("universal-client-arm64-v8a.apk", "universal-client-x86.apk"), new String[]{"x86_64", "x86"}, ""));
        assertEquals("app-armeabi-v7a.apk", select(
                Arrays.asList("app-armeabi-v7a.apk", "app-x86.apk"), ARM64_DEVICE, ""));
    }

    @Test
    public void sameAbiTwiceIsAmbiguous() {
        assertEquals("AMBIGUOUS", select(
                Arrays.asList("a-arm64-v8a.apk", "b-arm64-v8a.apk"), ARM64_DEVICE, ""));
    }

    @Test
    public void noMatchingApk() {
        assertNull(select(Arrays.asList("app-x86.apk", "SHA256SUMS"), ARM64_DEVICE, ""));
        assertNull(select(Collections.singletonList("app-x86_64.apk"), new String[]{"x86"}, ""));
        assertNull(select(Collections.singletonList("SHA256SUMS"), ARM64_DEVICE, ""));
        assertNull(select(null, ARM64_DEVICE, ""));
        // A filter does not let an APK for a foreign ABI through.
        assertNull(select(Collections.singletonList("app-lite-x86.apk"), ARM64_DEVICE, "-lite"));
    }
}
