package vn.mini.bank.iam.application;

import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import vn.mini.bank.iam.CustomerAccounts;
import vn.mini.bank.iam.domain.PasswordPolicy;
import vn.mini.bank.iam.domain.PhoneNumber;
import vn.mini.bank.iam.domain.Role;
import vn.mini.bank.iam.domain.UserRepository;
import vn.mini.bank.iam.domain.UserStatus;

@Service
class CustomerAccountsService implements CustomerAccounts {

    private final UserRepository users;
    private final AuthService auth;

    private final PasswordEncoder encoder;

    CustomerAccountsService(UserRepository users, AuthService auth, PasswordEncoder encoder) {
        this.encoder = encoder;
        this.users = users;
        this.auth = auth;
    }

    @Override
    public Optional<Summary> findByPhone(String phone) {
        return users.findByPhone(normalize(phone))
                .map(u ->
                        new Summary(
                                u.id(),
                                u.role() == Role.CUSTOMER,
                                u.status() == UserStatus.ACTIVE,
                                u.displayName()));
    }

    @Override
    public boolean samePhone(String first, String second) {
        var a = PhoneNumber.normalize(first);
        return a.isPresent() && a.equals(PhoneNumber.normalize(second));
    }

    @Override
    public boolean passwordMatches(String phone, String password) {
        return users.findByPhone(normalize(phone))
                .map(u -> encoder.matches(password, u.passwordHash()))
                .orElse(false);
    }

    @Override
    public UUID register(String phone, String password, String displayName) {
        String e164 = normalize(phone);
        var violations = PasswordPolicy.violations(password);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException("password violates the policy: " + violations);
        }
        return auth.register(new RegisterCommand(e164, password, displayName)).id();
    }

    private static String normalize(String phone) {
        return PhoneNumber.normalize(phone)
                .orElseThrow(() -> new IllegalArgumentException("phone is not valid"));
    }
}
