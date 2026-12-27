package dio.budgeting.infraestructure.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class V1UnhandledExceptionFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(V1UnhandledExceptionFilter.class);
    private static final String INTERNAL_ERROR_PROBLEM_JSON = "{\"title\":\"Internal Server Error\",\"status\":500}";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            filterChain.doFilter(request, response);
        } catch (AuthenticationServiceException ex) {
            writeInternalError(response, ex);
        } catch (AuthenticationException | AccessDeniedException ex) {
            throw ex;
        } catch (Exception ex) {
            writeInternalError(response, ex);
        }
    }

    private static void writeInternalError(HttpServletResponse response, Exception ex) throws IOException {
        log.error("Unhandled failure in /v1 request", ex);
        if (!response.isCommitted()) {
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.getWriter().write(INTERNAL_ERROR_PROBLEM_JSON);
        }
    }
}
