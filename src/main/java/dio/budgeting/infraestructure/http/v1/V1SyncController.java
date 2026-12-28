package dio.budgeting.infraestructure.http.v1;

import com.fasterxml.jackson.annotation.JsonInclude;
import dio.budgeting.application.port.in.V1SyncUseCase;
import dio.budgeting.application.v1.V1Account;
import dio.budgeting.application.v1.V1SyncChangeResult;
import dio.budgeting.application.v1.V1SyncResult;
import dio.budgeting.infraestructure.http.v1.V1ExpenseController.V1ExpenseResponse;
import dio.budgeting.infraestructure.http.v1.V1SubscriptionController.V1SubscriptionResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

@RestController
@RequestMapping("/v1/sync")
public class V1SyncController {

    public static final int MAX_BODY_BYTES = 1_048_576;

    private final V1SyncUseCase v1SyncUseCase;
    private final JsonMapper jsonMapper;

    public V1SyncController(V1SyncUseCase v1SyncUseCase, JsonMapper jsonMapper) {
        this.v1SyncUseCase = v1SyncUseCase;
        this.jsonMapper = jsonMapper;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public V1SyncResponse sync(HttpServletRequest request, Authentication authentication) throws IOException {
        byte[] bodyBytes = readBoundedBody(request);
        JsonNode root = parseJsonBody(bodyBytes);
        V1SyncRequestParser.ParsedSyncRequest parsed = V1SyncRequestParser.parse(root);

        V1Account account = (V1Account) authentication.getPrincipal();
        V1SyncResult result = v1SyncUseCase.sync(account.id(), parsed.cursor(), parsed.changes());

        return new V1SyncResponse(
                result.cursor(),
                result.hasMore(),
                result.results().stream().map(V1ChangeResultResponse::from).toList(),
                result.categories().stream().map(V1CategoryResponse::from).toList(),
                result.expenses().stream().map(V1ExpenseResponse::from).toList(),
                result.subscriptions().stream().map(V1SubscriptionResponse::from).toList()
        );
    }

    private static byte[] readBoundedBody(HttpServletRequest request) throws IOException {
        long contentLength = request.getContentLengthLong();
        if (contentLength > MAX_BODY_BYTES) {
            throw new V1PayloadTooLargeException("Request body exceeds " + MAX_BODY_BYTES + " bytes");
        }

        int initialCapacity = contentLength > 0 ? (int) Math.min(contentLength, 65_536) : 4096;
        ByteArrayOutputStream out = new ByteArrayOutputStream(initialCapacity);
        byte[] buffer = new byte[8192];
        int totalRead = 0;

        try (InputStream in = request.getInputStream()) {
            int n;
            while ((n = in.read(buffer)) != -1) {
                totalRead += n;
                if (totalRead > MAX_BODY_BYTES) {
                    throw new V1PayloadTooLargeException("Request body exceeds " + MAX_BODY_BYTES + " bytes");
                }
                out.write(buffer, 0, n);
            }
        }
        return out.toByteArray();
    }

    private JsonNode parseJsonBody(byte[] bodyBytes) {
        if (bodyBytes.length == 0) {
            throw new V1ValidationException("Invalid request body");
        }
        try {
            return jsonMapper.readerFor(JsonNode.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(bodyBytes);
        } catch (JacksonException ex) {
            throw new V1ValidationException("Invalid request body");
        }
    }

    public record V1SyncResponse(
            long cursor,
            boolean hasMore,
            List<V1ChangeResultResponse> results,
            List<V1CategoryResponse> categories,
            List<V1ExpenseResponse> expenses,
            List<V1SubscriptionResponse> subscriptions
    ) {
    }

    public record V1ChangeResultResponse(
            String changeId,
            String status,
            @JsonInclude(JsonInclude.Include.ALWAYS) String reason
    ) {
        static V1ChangeResultResponse from(V1SyncChangeResult result) {
            return new V1ChangeResultResponse(
                    result.changeId().toString(),
                    result.status().wireValue(),
                    result.reason()
            );
        }
    }
}
