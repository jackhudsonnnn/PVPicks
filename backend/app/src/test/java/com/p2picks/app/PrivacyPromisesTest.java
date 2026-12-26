package com.p2picks.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The Privacy page's promises kept outside the backend's code: backups, server logs and the providers named. */
class PrivacyPromisesTest {
    @Test
    void backupsAreGoneWithinTheDaysThePageSays() throws Exception {
        JsonNode rule = new ObjectMapper().readTree(PrivacyPage.read("infra/backup/aws/lifecycle.json"))
                .path("Rules").path(0);
        int kept = rule.path("Expiration").path("Days").asInt();
        int gone = kept + rule.path("NoncurrentVersionExpiration").path("NoncurrentDays").asInt();
        assertThat(PrivacyPage.text()).contains("Backups are kept for up to " + kept + " days and are gone for good within "
                + gone + ".");
        assertThat(PrivacyPage.read("infra/backup/backup.sh")).as("dumps kept on the server, well inside that")
                .contains("the last 3 dumps stay on the server");
    }

    @Test
    void serverLogsDontRecordAddresses() throws IOException {
        assertThat(PrivacyPage.text()).contains("Server logs don't record your IP address or email.");
        String caddy = PrivacyPage.read("infra/caddy/Caddyfile");
        assertThat(caddy).as("Caddy's warnings and errors drop the visitor's address and headers")
                .contains("request>remote_ip delete", "request>client_ip delete", "request>headers delete",
                        "error regexp", "msg regexp");
        assertThat(caddy).as("a failed request doesn't log a share link that still works")
                .contains("request>uri regexp `(share-links|invite)/[^/?]+`");
        assertThat(caddy.lines().map(String::strip).filter(line -> line.startsWith("log") && !line.startsWith("log default")))
                .as("no access log").isEmpty();
        // The backend's own log lines never name an address or an email.
        try (Stream<Path> files = Files.walk(Path.of(PrivacyPage.root(), "backend/app/src/main/java"))) {
            List<String> leaks = files.filter(file -> file.toString().endsWith(".java")).flatMap(file -> {
                try {
                    return Files.readAllLines(file).stream().map(String::strip)
                            .filter(line -> LOG_CALL.matcher(line).find() && PERSONAL.matcher(line).find())
                            .map(line -> file.getFileName() + ": " + line);
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
            }).toList();
            assertThat(leaks).isEmpty();
        }
    }

    private static final Pattern LOG_CALL = Pattern.compile("\\blog\\.(trace|debug|info|warn|error)\\(");
    private static final Pattern PERSONAL = Pattern.compile("(?i)email|getRemoteAddr|remoteAddress|clientIp");

    @Test
    void googleServesOnlySignIn() {
        assertThat(PrivacyPage.text()).contains("hosting (Amazon Web Services) and Google for sign-in.");
        assertThat(PrivacyPage.read("client/src/routes/__root.tsx") + PrivacyPage.read("client/src/styles.css"))
                .as("fonts are bundled, not fetched from Google").doesNotContain("fonts.googleapis", "fonts.gstatic");
    }
}
