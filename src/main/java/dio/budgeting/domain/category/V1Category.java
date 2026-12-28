package dio.budgeting.domain.category;

public record V1Category(
        String id,
        String name,
        boolean deleted,
        long updatedAt
) {
    public V1Category withUpdatedAt(long updatedAt) {
        return new V1Category(id, name, deleted, updatedAt);
    }

    public UserCategory toUserCategory(Long ownerId) {
        return new UserCategory(ownerId, id, name, deleted, updatedAt);
    }
}
