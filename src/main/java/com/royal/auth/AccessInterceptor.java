package com.royal.auth;

import com.royal.common.ApiException;
import com.royal.subscription.SubscriptionService;
import com.royal.tenant.Organizations;
import com.royal.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Default deny: a controller method with no access annotation is refused for everyone.
 * Also fixes the company for the request. A user works inside their own company. A SUPER_ADMIN may
 * name another company in X-Organization-Id to support it; nobody else can leave their own.
 */
@Component
public class AccessInterceptor implements HandlerInterceptor {
    public static final String ORGANIZATION_HEADER = "X-Organization-Id";

    private final SessionService sessions;
    private final Organizations organizations;
    private final SubscriptionService subscriptions;

    public AccessInterceptor(SessionService sessions, Organizations organizations, SubscriptionService subscriptions) {
        this.sessions = sessions;
        this.organizations = organizations;
        this.subscriptions = subscriptions;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        TenantContext.clear();
        if (!(handler instanceof HandlerMethod method)) return true;
        if (method.hasMethodAnnotation(PublicEndpoint.class)) return true;

        CurrentUser user = sessions.require(request.getHeader(HttpHeaders.AUTHORIZATION));
        Requires requires = method.getMethodAnnotation(Requires.class);
        boolean allowed = requires != null
                ? user.role().permissions().contains(requires.value())
                : method.hasMethodAnnotation(SignedIn.class);
        if (!allowed) throw ApiException.forbidden();

        long organizationId = user.organizationId();
        String requested = request.getHeader(ORGANIZATION_HEADER);
        if (requested != null && !requested.isBlank()) {
            if (user.role() != Role.SUPER_ADMIN) throw ApiException.forbidden();
            try {
                organizationId = Long.parseLong(requested.trim());
            } catch (NumberFormatException e) {
                throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_ORGANIZATION",
                        ORGANIZATION_HEADER + " must be a company id");
            }
            if (organizations.findById(organizationId).isEmpty()) {
                throw new ApiException(org.springframework.http.HttpStatus.NOT_FOUND, "NOT_FOUND", "No such company");
            }
        }
        TenantContext.set(organizationId);
        // A suspended company can still sign in and read, but changes nothing.
        boolean write = !HttpMethod.GET.matches(request.getMethod()) && !HttpMethod.HEAD.matches(request.getMethod());
        if (write && !request.getRequestURI().startsWith("/api/auth/")) subscriptions.requireWritable();

        request.setAttribute(CurrentUser.ATTRIBUTE, user);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        TenantContext.clear();
    }
}
