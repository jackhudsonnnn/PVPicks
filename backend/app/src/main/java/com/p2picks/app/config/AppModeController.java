package com.p2picks.app.config;

import com.p2picks.app.common.AppMode;
import com.p2picks.app.common.FormRule;
import com.p2picks.app.common.FormRules;
import com.p2picks.app.security.GoogleSettings;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /config}, signed in or out: the backend's {@link AppMode} and whether Google sign-in is on, so the client
 * picks the right sign-in (Google, the demo picker in dev, sign-in codes on LAN) without guessing from which endpoints
 * exist, and every module's form rules
 * ({@link FormRules}), so the app's live hints use the server's own limits and words.
 */
@RestController
class AppModeController {
    record Config(String mode, boolean googleSignIn, Map<String, FormRule> forms) {}

    private final Config config;

    AppModeController(AppMode mode, GoogleSettings google, List<FormRules> rules) {
        Map<String, FormRule> forms = new TreeMap<>();
        for (FormRules module : rules) {
            module.rules().forEach((field, rule) -> {
                if (forms.putIfAbsent(field, rule) != null) {
                    throw new IllegalStateException("Two modules define the form field " + field);
                }
            });
        }
        this.config = new Config(mode.id(), google.enabled(), java.util.Collections.unmodifiableMap(forms));
    }

    @GetMapping("/config")
    ResponseEntity<Config> config() {
        return ResponseEntity.ok().body(config);
    }
}
