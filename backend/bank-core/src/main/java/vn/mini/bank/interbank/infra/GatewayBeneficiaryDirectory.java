package vn.mini.bank.interbank.infra;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.springframework.http.HttpMethod;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;

/**
 * Gọi {@code POST /internal/name-inquiry} của gateway. Phản hồi không ký, ký sai hoặc ngoài
 * 200/404/422 đều là {@code PARTNER_UNAVAILABLE} (fail-closed).
 */
class GatewayBeneficiaryDirectory implements BeneficiaryDirectory {

    private static final String PATH = "/internal/name-inquiry";
    private static final Pattern NAME = Pattern.compile("\"accountName\":\"([^\"\\\\]{1,100})\"");

    private final GatewayClient gateway;

    GatewayBeneficiaryDirectory(GatewayClient gateway) {
        this.gateway = gateway;
    }

    @Override
    public String accountName(String bankCode, String accountNumber) {
        // Hai giá trị đã được kiểm định dạng ở biên (chữ hoa/số), không cần escape.
        byte[] body =
                GatewayClient.utf8(
                        "{\"bankCode\":\"%s\",\"accountNumber\":\"%s\"}"
                                .formatted(bankCode, accountNumber));
        var reply = gateway.exchange(HttpMethod.POST, PATH, body, 4096);
        if (reply.status() == 404) {
            throw new InterbankException(InterbankErrorCode.BENEFICIARY_NOT_FOUND);
        }
        if (reply.status() == 422) {
            throw new InterbankException(InterbankErrorCode.BANK_NOT_SUPPORTED);
        }
        var name = NAME.matcher(new String(reply.body(), StandardCharsets.UTF_8));
        if (reply.status() != 200 || !name.find()) {
            throw new InterbankException(InterbankErrorCode.PARTNER_UNAVAILABLE);
        }
        return name.group(1);
    }
}
