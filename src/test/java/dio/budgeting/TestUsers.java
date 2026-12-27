package dio.budgeting;

import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.domain.user.UserRole;

public final class TestUsers {
    private TestUsers() {
    }

    public static User create(UserRepository userRepository,
                              PasswordHasher passwordHasher,
                              String email,
                              String rawPassword) {
        String normalizedEmail = email.trim().toLowerCase();
        return userRepository.save(new User(null, normalizedEmail, passwordHasher.encode(rawPassword), UserRole.USER, null));
    }
}
