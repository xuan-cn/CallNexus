package org.dromara.common.web.filter;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.dromara.common.core.utils.StringUtils;

import java.io.IOException;
import java.util.Locale;

/**
 * 内网环境可能拦截 PUT/DELETE。前端改用 POST，并通过请求头还原原始方法。
 */
public class HttpMethodOverrideFilter implements Filter {

    public static final String HEADER = "X-HTTP-Method-Override";

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
        throws IOException, ServletException {
        if (request instanceof HttpServletRequest servletRequest
            && "POST".equalsIgnoreCase(servletRequest.getMethod())) {
            String override = servletRequest.getHeader(HEADER);
            if (StringUtils.isNotBlank(override)) {
                String method = override.trim().toUpperCase(Locale.ROOT);
                if ("PUT".equals(method) || "DELETE".equals(method) || "PATCH".equals(method)) {
                    chain.doFilter(new HttpMethodRequestWrapper(servletRequest, method), response);
                    return;
                }
            }
        }
        chain.doFilter(request, response);
    }

    private static final class HttpMethodRequestWrapper extends HttpServletRequestWrapper {
        private final String method;

        private HttpMethodRequestWrapper(HttpServletRequest request, String method) {
            super(request);
            this.method = method;
        }

        @Override
        public String getMethod() {
            return method;
        }
    }
}
