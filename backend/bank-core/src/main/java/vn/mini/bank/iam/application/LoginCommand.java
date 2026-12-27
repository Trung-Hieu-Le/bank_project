package vn.mini.bank.iam.application;

/** Đầu vào đăng nhập. {@code toString} che SĐT và mật khẩu. */
public record LoginCommand(String phone, String password) {

    @Override
    public String toString() {
        return "LoginCommand[phone=***, password=***]";
    }
}
