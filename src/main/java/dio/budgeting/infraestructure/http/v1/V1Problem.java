package dio.budgeting.infraestructure.http.v1;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record V1Problem(String title, int status, String detail) {
    public V1Problem(String title, int status) {
        this(title, status, null);
    }
}
