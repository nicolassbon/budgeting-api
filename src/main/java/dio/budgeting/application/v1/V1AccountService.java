package dio.budgeting.application.v1;

import dio.budgeting.application.port.in.V1AccountUseCase;
import dio.budgeting.application.port.out.PasswordHasher;
import dio.budgeting.application.port.out.TransactionRunner;
import dio.budgeting.domain.category.DefaultCategories;
import dio.budgeting.domain.category.UserCategoryRepository;
import dio.budgeting.domain.user.User;
import dio.budgeting.domain.user.UserAlreadyExistsException;
import dio.budgeting.domain.user.UserRepository;
import dio.budgeting.domain.user.UserRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

public class V1AccountService implements V1AccountUseCase {

    private static final Logger log = LoggerFactory.getLogger(V1AccountService.class);
    private static final int RANDOM_PASSWORD_BYTES = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final UserCategoryRepository userCategoryRepository;
    private final PasswordHasher passwordHasher;
    private final TransactionRunner transactionRunner;

    public V1AccountService(UserRepository userRepository,
                            UserCategoryRepository userCategoryRepository,
                            PasswordHasher passwordHasher,
                            TransactionRunner transactionRunner) {
        this.userRepository = userRepository;
        this.userCategoryRepository = userCategoryRepository;
        this.passwordHasher = passwordHasher;
        this.transactionRunner = transactionRunner;
    }

    @Override
    public V1Account resolveOrCreate(UUID sub, String rawEmail) {
        if (sub == null) {
            throw new V1InvalidTokenClaimsException("Missing token subject");
        }
        String normalizedEmail = normalizeEmail(rawEmail);

        Optional<User> existing = transactionRunner.executeReadOnly(() -> userRepository.findBySub(sub));
        if (existing.isPresent()) {
            return V1Account.from(existing.get());
        }

        try {
            return transactionRunner.execute(() -> createIfAbsent(sub, normalizedEmail));
        } catch (UserAlreadyExistsException ex) {
            return transactionRunner.executeReadOnly(() -> userRepository.findBySub(sub))
                    .map(V1Account::from)
                    .orElseThrow(() -> {
                        log.warn("Rejected /v1 account provisioning due to email conflict with an existing account");
                        return new V1AccountConflictException();
                    });
        }
    }

    private V1Account createIfAbsent(UUID sub, String normalizedEmail) {
        Optional<User> existingBySub = userRepository.findBySub(sub);
        if (existingBySub.isPresent()) {
            return V1Account.from(existingBySub.get());
        }

        Optional<User> existingByEmail = userRepository.findByEmail(normalizedEmail);
        if (existingByEmail.isPresent()) {
            if (sub.equals(existingByEmail.get().sub())) {
                return V1Account.from(existingByEmail.get());
            }
            log.warn("Rejected /v1 account provisioning due to email conflict with an existing account");
            throw new V1AccountConflictException();
        }

        User created = userRepository.save(new User(
                null,
                normalizedEmail,
                passwordHasher.encode(generateRandomPassword()),
                UserRole.USER,
                null,
                sub
        ));
        userCategoryRepository.saveAll(DefaultCategories.forOwner(created.id()));
        return V1Account.from(created);
    }

    private static String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new V1InvalidTokenClaimsException("Missing token email");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static String generateRandomPassword() {
        byte[] bytes = new byte[RANDOM_PASSWORD_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
