package vn.mini.bank.interbank.infra;

import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpMethod;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.interbank.domain.PartnerStatement;

/** Gọi {@code GET /internal/statement?date=} của gateway. */
class GatewayPartnerStatement implements PartnerStatement {

    /** Khoảng 25.000 dòng một ngày; lớn hơn thì coi như không lấy được. */
    static final int MAX_BYTES = 5 * 1024 * 1024;

    private record Statement(List<Item> items) {}

    private final GatewayClient gateway;
    private final JsonMapper json;

    GatewayPartnerStatement(GatewayClient gateway, JsonMapper json) {
        this.gateway = gateway;
        this.json = json;
    }

    @Override
    public List<Item> forDate(LocalDate date) {
        var reply =
                gateway.exchange(
                        HttpMethod.GET, "/internal/statement?date=" + date, new byte[0], MAX_BYTES);
        if (reply.status() != 200) {
            throw new InterbankException(InterbankErrorCode.PARTNER_UNAVAILABLE);
        }
        try {
            var items = json.readValue(reply.body(), Statement.class).items();
            // default-property-inclusion non_empty: ngày không có lệnh thì không có trường items.
            return items == null ? List.of() : items;
        } catch (JacksonException e) {
            throw new InterbankException(InterbankErrorCode.PARTNER_UNAVAILABLE);
        }
    }
}
