package vn.mini.bank.napas;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.napas.TransferStore.Result;
import vn.mini.bank.napas.TransferStore.Scenario;

/** Công cụ demo (EXT-03), không ký: chỉ được mở trên máy cục bộ. */
@RestController
class DemoController {

    record ScenarioRequest(@NotNull Scenario scenario) {}

    /** Bỏ {@code partnerTxnId} thì sinh mã mới; điền mã cũ để mô phỏng đối tác gửi lại. */
    record InboundDemo(
            @Pattern(regexp = "[A-Z0-9]{3,10}") String bankCode,
            @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String partnerTxnId,
            @NotNull @Pattern(regexp = "[0-9]{6,19}") String accountNumber,
            @NotNull @Pattern(regexp = "[1-9][0-9]{0,14}") String amount,
            @Size(max = 140) String note,
            @Size(max = 100) String senderName) {}

    record InboundOutcome(String partnerTxnId, List<InboundSender.Attempt> attempts) {}

    private final TransferStore store;
    private final InboundSender sender;

    DemoController(TransferStore store, InboundSender sender) {
        this.store = store;
        this.sender = sender;
    }

    /** Kịch bản {@code DUPLICATE} gửi cùng một lệnh đến hai lần: chỉ được ghi có một lần. */
    @PostMapping("/demo/inbound")
    InboundOutcome inbound(@Valid @RequestBody InboundDemo body) {
        var inbound =
                new InboundSender.Inbound(
                        body.bankCode() == null ? PartnerData.BANKS.get(0).code() : body.bankCode(),
                        body.partnerTxnId() == null
                                ? "NPI" + UUID.randomUUID().toString().replace("-", "")
                                : body.partnerTxnId(),
                        body.accountNumber(),
                        body.amount(),
                        body.note(),
                        body.senderName() == null ? "NGUOI GUI THU" : body.senderName());
        int times = store.scenario() == Scenario.DUPLICATE ? 2 : 1;
        var attempts = Stream.generate(() -> deliver(inbound)).limit(times).toList();
        return new InboundOutcome(inbound.partnerTxnId(), attempts);
    }

    /** Gửi và ghi vào sao kê của đối tác. Bị từ chối định dạng (400, 409) thì không ghi. */
    private InboundSender.Attempt deliver(InboundSender.Inbound inbound) {
        Instant at = Instant.now();
        var attempt = sender.send(inbound);
        if (attempt.status() != 400 && attempt.status() != 409) {
            Result result =
                    "ACCEPTED".equals(attempt.result())
                            ? Result.SUCCESS
                            : "REJECTED".equals(attempt.result())
                                    ? Result.REJECTED
                                    : Result.PROCESSING;
            store.recordInbound(
                    new TransferStore.Inbound(
                            inbound.bankCode(),
                            inbound.partnerTxnId(),
                            inbound.amount(),
                            result,
                            at));
        }
        return attempt;
    }

    @PostMapping("/demo/scenario")
    ScenarioRequest scenario(@Valid @RequestBody ScenarioRequest body) {
        store.scenario(body.scenario());
        return body;
    }
}
