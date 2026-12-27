package dio.budgeting.infraestructure.http.v1;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class V1NotFoundExceptionResolver implements HandlerExceptionResolver {

    private static final Logger log = LoggerFactory.getLogger(V1NotFoundExceptionResolver.class);

    @Override
    public ModelAndView resolveException(HttpServletRequest request,
                                         HttpServletResponse response,
                                         Object handler,
                                         Exception ex) {
        if (!isV1Request(request)) {
            return null;
        }
        if (ex instanceof NoResourceFoundException || ex instanceof NoHandlerFoundException) {
            writeProblem(response, HttpStatus.NOT_FOUND);
            return new ModelAndView();
        }
        if (ex instanceof HttpRequestMethodNotSupportedException methodEx) {
            Set<HttpMethod> supported = methodEx.getSupportedHttpMethods();
            if (supported != null && !supported.isEmpty()) {
                response.setHeader(HttpHeaders.ALLOW, supported.stream().map(HttpMethod::name).collect(Collectors.joining(", ")));
            }
            writeProblem(response, HttpStatus.METHOD_NOT_ALLOWED);
            return new ModelAndView();
        }
        if (ex instanceof HttpMediaTypeNotAcceptableException) {
            writeProblem(response, HttpStatus.NOT_ACCEPTABLE);
            return new ModelAndView();
        }
        if (ex instanceof HttpMediaTypeNotSupportedException) {
            writeProblem(response, HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            return new ModelAndView();
        }
        return null;
    }

    private static boolean isV1Request(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return "/v1".equals(uri) || (uri != null && uri.startsWith("/v1/"));
    }

    private static void writeProblem(HttpServletResponse response, HttpStatus status) {
        try {
            response.setStatus(status.value());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.getWriter().write("{\"title\":\"" + status.getReasonPhrase() + "\",\"status\":" + status.value() + "}");
        } catch (IOException ioEx) {
            log.warn("Failed to write {} problem response for /v1 request", status.value(), ioEx);
        }
    }
}
