package dio.budgeting.application.v1;

import dio.budgeting.domain.user.User;

import java.util.UUID;

public record V1Account(Long id, String email, UUID sub) {

    public static V1Account from(User user) {
        return new V1Account(user.id(), user.email(), user.sub());
    }
}
