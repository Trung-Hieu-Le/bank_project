package vn.mini.bank.iam.application;

import java.util.UUID;
import vn.mini.bank.iam.domain.Role;

/** Cổng cấp access token (cài đặt JWT ở {@code infra}). */
public interface TokenIssuer {

    String issue(UUID userId, Role role);
}
