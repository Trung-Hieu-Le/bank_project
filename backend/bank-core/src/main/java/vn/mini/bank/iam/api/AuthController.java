package vn.mini.bank.iam.api;

import jakarta.validation.Valid;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.iam.application.AuthService;
import vn.mini.bank.iam.application.LoginCommand;
import vn.mini.bank.iam.application.RegisterCommand;

/** Endpoint xác thực. P7: {@code register}. */
@RestController
@RequestMapping("/auth")
class AuthController {

    private final AuthService auth;

    AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/register")
    ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request) {
        var user =
                auth.register(
                        new RegisterCommand(
                                request.phone(), request.password(), request.displayName()));
        return ResponseEntity.status(HttpStatus.CREATED).body(UserResponse.from(user));
    }

    @PostMapping("/refresh")
    ResponseEntity<LoginResponse> refresh(@RequestBody RefreshRequest request) {
        var result = auth.refresh(request.refreshToken());
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(LoginResponse.from(result));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@RequestBody LogoutRequest request) {
        auth.logout(request.refreshToken(), Boolean.TRUE.equals(request.allSessions()));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/change-password")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<Void> changePassword(
            Principal principal, @Valid @RequestBody ChangePasswordRequest request) {
        auth.changePassword(
                UUID.fromString(principal.getName()), request.oldPassword(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/login")
    ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        var result = auth.login(new LoginCommand(request.phone(), request.password()));
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store") // phản hồi chứa token, không để cache
                .body(LoginResponse.from(result));
    }
}
