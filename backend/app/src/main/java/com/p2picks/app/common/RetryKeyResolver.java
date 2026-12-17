package com.p2picks.app.common;

import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Resolves {@link RetryKey} parameters from the {@code Idempotency-Key} header, refusing an unusable one. */
@Configuration
class RetryKeyResolver implements WebMvcConfigurer, HandlerMethodArgumentResolver {
    static final String HEADER = "Idempotency-Key";

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(this);
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(RetryKey.class) && parameter.getParameterType() == String.class;
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
            NativeWebRequest request, WebDataBinderFactory binders) {
        String key = request.getHeader(HEADER);
        if (!IdempotencyGuard.validKey(key)) throw new Refusal(400, "bad_idempotency_key", ApiErrors.BAD_KEY);
        return key;
    }
}
