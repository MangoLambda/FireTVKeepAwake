package ca.awake.display;

final class DisplayState {
    static boolean validUrl(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            return ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getPort() != 0 && uri.getPort() <= 65535 && url.length() <= 2000;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    enum Action { KEEP_AWAKE, WAIT, REOPEN, FAILED }
    private long nextAttempt = -1;
    private int attempts;

    Action check(boolean interactive, boolean silk, boolean home, long now) {
        if (!interactive || silk || !home) {
            nextAttempt = -1;
            attempts = 0;
            return interactive && silk ? Action.KEEP_AWAKE : Action.WAIT;
        }
        if (nextAttempt < 0) nextAttempt = now + 10_000;
        if (now < nextAttempt) return Action.WAIT;
        if (attempts >= 3) return Action.FAILED;
        attempts++;
        nextAttempt = now + 30_000;
        return Action.REOPEN;
    }
}
