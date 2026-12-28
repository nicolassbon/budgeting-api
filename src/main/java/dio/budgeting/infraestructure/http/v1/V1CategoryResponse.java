package dio.budgeting.infraestructure.http.v1;

import dio.budgeting.domain.category.V1Category;

public record V1CategoryResponse(
        String id,
        String name,
        boolean deleted,
        long updatedAt
) {
    static V1CategoryResponse from(V1Category category) {
        return new V1CategoryResponse(
                category.id(),
                category.name(),
                category.deleted(),
                category.updatedAt()
        );
    }
}
