package org.openmrs.module.fua.web.controller;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.openmrs.module.fua.web.utils.FuaAccess;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/** Handle FUA denials before OpenMRS renders an uncaught exception as a successful JSON response. */
@Component
@Order(0)
public final class FuaAccessExceptionResolver implements HandlerExceptionResolver {

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response,
            Object handler, Exception exception) {
        if (!(exception instanceof FuaAccess.AuthenticationRequired) && !(exception instanceof FuaAccess.AccessDenied)) {
            return null;
        }
        ResponseStatus status = exception.getClass().getAnnotation(ResponseStatus.class);
        response.setStatus(status.value().value());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return new ModelAndView();
    }
}
