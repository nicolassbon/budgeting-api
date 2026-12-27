package dio.budgeting.domain.category;

public record UserCategory(Long ownerId, String id, String name, boolean deleted, long updatedAt) {
}
