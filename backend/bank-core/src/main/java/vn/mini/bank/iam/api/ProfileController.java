package vn.mini.bank.iam.api;

import java.security.Principal;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.iam.application.ProfileService;

/** {@code GET /me} (API-06): luôn là hồ sơ của chính chủ token, không nhận id từ client. */
@RestController
class ProfileController {

    private final ProfileService profile;

    ProfileController(ProfileService profile) {
        this.profile = profile;
    }

    @GetMapping("/me")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public UserResponse me(Principal principal) {
        return UserResponse.from(profile.me(UUID.fromString(principal.getName())));
    }
}
