package com.p2picks.app.common;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Spring MVC's own request errors (an unreadable body, an id that isn't a UUID, a missing parameter, an unknown path,
 * the wrong method or media type) as the API's {@code {code, message}} body with their real status. Handled here,
 * inside the request: left to the servlet's error page they'd lose the session and reach clients as a 401, which
 * the app reads as a signed-out session.
 */
@RestControllerAdvice
class FrameworkErrors extends ResponseEntityExceptionHandler {
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        String code = switch (status.value()) {
            case 400 -> "bad_request";
            case 404 -> "not_found";
            case 405 -> "method_not_allowed";
            case 406 -> "not_acceptable";
            case 413 -> "payload_too_large";
            case 415 -> "unsupported_media_type";
            default -> status.is5xxServerError() ? "server_error" : "bad_request";
        };
        // A player sees these only when the app and server disagree (an old page after a deploy): say to refresh.
        String message = switch (code) {
            case "not_found" -> "That page or item isn't here anymore. Refresh and try again.";
            case "payload_too_large" -> "That's too much to send at once. Shorten it and try again.";
            case "server_error" -> "Something went wrong on our side. Try again in a moment.";
            default -> "That request couldn't be read. Refresh the page and try again.";
        };
        ResponseEntity<java.util.Map<String, String>> error = ApiErrors.error(status.value(), code, message);
        HttpHeaders merged = new HttpHeaders();
        merged.addAll(headers);
        merged.addAll(error.getHeaders());
        return ResponseEntity.status(status).headers(merged).body(error.getBody());
    }
}
