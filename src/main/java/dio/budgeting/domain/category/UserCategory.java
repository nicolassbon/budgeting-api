package dio.budgeting.domain.category;

public record UserCategory(Long ownerId, String id, String name, boolean deleted, long updatedAt) {
    public V1Category toV1Category() {
        return new V1Category(id, name, deleted, updatedAt);
    }
}
