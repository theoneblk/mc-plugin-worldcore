package dev.example.worldcore.api;

/** The WorldCore API version and the rule for checking compatibility between versions. */
public final class ApiVersion {

    /** The API version this build of WorldCore provides. */
    public static final String CURRENT = "1.0.0-SNAPSHOT";

    private ApiVersion() {
    }

    /**
     * Tells whether an installed API version can serve a plugin built against another version.
     *
     * <p>Compatible means the major versions are equal and the installed version is not older than
     * the built-against version, comparing minor and patch as numbers. Before 1.0 the minor versions must
     * also be equal, because a 0.x minor may break the API. A suffix such as
     * {@code -SNAPSHOT} is ignored. Malformed input returns false.
     *
     * @param installed the version of the installed WorldCore
     * @param builtAgainst the version the plugin was built against
     * @return true if the installed version is compatible
     */
    public static boolean isCompatible(String installed, String builtAgainst) {
        int[] have = parse(installed);
        int[] need = parse(builtAgainst);
        if (have == null || need == null || have[0] != need[0]) {
            return false;
        }
        if (have[1] != need[1]) {
            return have[0] > 0 && have[1] > need[1];
        }
        return have[2] >= need[2];
    }

    private static int[] parse(String version) {
        if (version == null) {
            return null;
        }
        int dash = version.indexOf('-');
        String core = dash >= 0 ? version.substring(0, dash) : version;
        String[] parts = core.split("\\.", -1);
        if (parts.length != 3) {
            return null;
        }
        int[] numbers = new int[3];
        for (int i = 0; i < 3; i++) {
            String part = parts[i];
            if (part.isEmpty() || !part.chars().allMatch(c -> c >= '0' && c <= '9')) {
                return null;
            }
            try {
                numbers[i] = Integer.parseInt(part);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return numbers;
    }
}
