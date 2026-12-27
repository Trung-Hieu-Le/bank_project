package vn.mini.bank.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;

class HmacSignatureTest {

    private static final String KEY = "test-only-key-0123456789-abcdefghij";
    private static final long NOW = 1_800_000_000L;
    private static final byte[] BODY = "{\"amount\":\"150000\"}".getBytes(StandardCharsets.UTF_8);

    private final HmacSigner signer = new HmacSigner(KEY);
    private final HmacVerifier verifier =
            new HmacVerifier(signer, Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC));

    private boolean verify(String method, String path, long ts, String signature, byte[] body) {
        return verifier.verifyRequest(method, path, Long.toString(ts), signature, body);
    }

    @Test
    void canonicalStringMatchesDesign() throws Exception {
        String bodyHash =
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(BODY));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String expected =
                HexFormat.of()
                        .formatHex(
                                mac.doFinal(
                                        ("POST\n/transfers?a=1\n" + NOW + "\n" + bodyHash)
                                                .getBytes(StandardCharsets.UTF_8)));

        assertThat(signer.signRequest("POST", "/transfers?a=1", NOW, BODY)).isEqualTo(expected);
    }

    @Test
    void acceptsValidRequestAtWindowEdge() {
        for (long ts : new long[] {NOW, NOW - 300, NOW + 300}) {
            String signature = signer.signRequest("POST", "/transfers", ts, BODY);
            assertThat(verify("POST", "/transfers", ts, signature, BODY)).isTrue();
        }
    }

    @Test
    void rejectsStaleOrFutureTimestamp() {
        for (long ts : new long[] {NOW - 301, NOW + 301}) {
            String signature = signer.signRequest("POST", "/transfers", ts, BODY);
            assertThat(verify("POST", "/transfers", ts, signature, BODY)).isFalse();
        }
    }

    @Test
    void rejectsAnyTamperedPart() {
        String signature = signer.signRequest("POST", "/transfers", NOW, BODY);
        byte[] otherBody = "{\"amount\":\"950000\"}".getBytes(StandardCharsets.UTF_8);

        assertThat(verify("PUT", "/transfers", NOW, signature, BODY)).isFalse();
        assertThat(verify("POST", "/transfers?x=1", NOW, signature, BODY)).isFalse();
        assertThat(verify("POST", "/transfers", NOW + 1, signature, BODY)).isFalse();
        assertThat(verify("POST", "/transfers", NOW, signature, otherBody)).isFalse();
    }

    @Test
    void rejectsMissingOrMalformedHeadersAndWrongKey() {
        String signature = signer.signRequest("GET", "/banks", NOW, new byte[0]);
        String other =
                new HmacSigner("another-test-key-0123456789-abcdefg")
                        .signRequest("GET", "/banks", NOW, new byte[0]);

        assertThat(verifier.verifyRequest("GET", "/banks", null, signature, new byte[0])).isFalse();
        assertThat(verifier.verifyRequest("GET", "/banks", "abc", signature, new byte[0]))
                .isFalse();
        assertThat(verify("GET", "/banks", NOW, null, new byte[0])).isFalse();
        assertThat(verify("GET", "/banks", NOW, other, new byte[0])).isFalse();
    }

    @Test
    void requestSignatureCannotBeReusedAsResponse() {
        String request = signer.signRequest("GET", "/banks", NOW, BODY);
        String response = signer.signResponse(200, "/banks", NOW, BODY);

        assertThat(verifier.verifyResponse(200, "/banks", "" + NOW, response, BODY)).isTrue();
        assertThat(verifier.verifyResponse(200, "/banks", "" + NOW, request, BODY)).isFalse();
        assertThat(verifier.verifyResponse(404, "/banks", "" + NOW, response, BODY)).isFalse();
    }

    @Test
    void refusesShortOrMissingKey() {
        assertThatThrownBy(() -> new HmacSigner("x".repeat(31)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new HmacSigner(null)).isInstanceOf(IllegalStateException.class);
    }
}
