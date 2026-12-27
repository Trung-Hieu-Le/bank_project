package vn.mini.bank.iam.application;

import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.mini.bank.iam.domain.IamErrorCode;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.iam.domain.UserAccount;
import vn.mini.bank.iam.domain.UserRepository;
import vn.mini.bank.iam.domain.UserStatus;

/** Hồ sơ của chính người dùng (UC-06). */
@Service
public class ProfileService {

    private final UserRepository users;

    public ProfileService(UserRepository users) {
        this.users = users;
    }

    /** Người dùng lấy từ {@code sub} của token; không còn hoặc DISABLED → UNAUTHENTICATED. */
    public UserAccount me(UUID userId) {
        return users.findById(userId)
                .filter(u -> u.status() == UserStatus.ACTIVE)
                .orElseThrow(() -> new IamException(IamErrorCode.UNAUTHENTICATED));
    }
}
