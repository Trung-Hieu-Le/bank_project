package vn.mini.bank.iam.application;

/** Đầu vào đã qua validation ở biên. {@code toString} che mật khẩu. */
public record RegisterCommand(String phone, String password, String displayName) {

    @Override
    public String toString() {
        return "RegisterCommand[phone=***, password=***]";
    }
}
