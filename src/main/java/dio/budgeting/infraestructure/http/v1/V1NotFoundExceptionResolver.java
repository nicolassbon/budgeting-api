package dio.budgeting.infraestructure.http.v1;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class V1NotFoundExceptionResolver implements HandlerExceptionResolver {

    private static final Logger log = LoggerFactory.getLogger(V1NotFoundExceptionResolver.class);
    private static final String NOT_FOUND_PROBLEM_JSON = "{\"title\":\"Not Found\",\"status\":404}";

    @Override
    public ModelAndView resolveException(HttpServletRequest request,
                                         HttpServletResponse response,
                                         Object handler,
                                         Exception ex) {
        if (!isV1Request(request)) {
            return null;
        }
        if (ex instanceof NoResourceFoundException || ex instanceof NoHandlerFoundException) {
            writeNotFound(response);
            return new ModelAndView();
        }
        return null;
    }

    private static boolean isV1Request(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return "/v1".equals(uri) || (uri != null && uri.startsWith("/v1/"));
    }

    private static void writeNotFound(HttpServletResponse response) {
        try {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.getWriter().write(NOT_FOUND_PROBLEM_JSON);
        } catch (IOException ioEx) {
            log.warn("Failed to write 404 problem response for /v1 request", ioEx);
        }
    }
}
