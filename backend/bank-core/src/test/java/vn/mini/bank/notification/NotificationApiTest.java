package vn.mini.bank.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mini.bank.notification.NotificationTestSupport.awaitRows;
import static vn.mini.bank.notification.NotificationTestSupport.masked;
import static vn.mini.bank.notification.NotificationTestSupport.transfer;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.support.TestTokens;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;
import vn.mini.bank.transfer.application.TransferService;

/** API-01..03 (DD notification T6, T7, T10): phân trang, đã đọc, truy cập chéo chủ. Dữ liệu giả. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@AutoConfigureMockMvc
class NotificationApiTest extends AbstractContainerTest {

    @Autowired MockMvc mvc;
    @Autowired TransferService service;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper mapper;

    TransferFixtures fx;
    Acct src;
    Acct dst;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        src = fx.account(fx.user(), 2_000_000);
        dst = fx.account(fx.user(), 0);
    }

    @Test
    void listShowsOnlyOwnSideWithContractFields() throws Exception {
        UUID ref = send(500_000, "tien com");

        var result = get(src.owner(), "CUSTOMER", "/notifications");
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        String body = result.getResponse().getContentAsString();
        JsonNode json = mapper.readTree(body);
        assertThat(json.get("page").asInt()).isZero();
        assertThat(json.get("size").asInt()).isEqualTo(20);
        assertThat(json.get("hasNext").asBoolean()).isFalse();
        assertThat(json.get("unreadCount").asInt()).isEqualTo(1);
        assertThat(json.get("items").size()).isEqualTo(1);
        JsonNode item = json.get("items").get(0);
        assertThat(item.propertyNames())
                .containsExactlyInAnyOrder(
                        "id",
                        "transferRef",
                        "direction",
                        "amount",
                        "currency",
                        "balanceAfter",
                        "note",
                        "accountMasked",
                        "counterpartyMasked",
                        "occurredAt",
                        "read");
        assertThat(item.get("transferRef").asString()).isEqualTo(ref.toString());
        assertThat(item.get("direction").asString()).isEqualTo("DEBIT");
        assertThat(item.get("amount").asString()).isEqualTo("500000");
        assertThat(item.get("currency").asString()).isEqualTo("VND");
        assertThat(item.get("balanceAfter").asString()).isEqualTo("1500000");
        assertThat(item.get("note").asString()).isEqualTo("tien com");
        assertThat(item.get("accountMasked").asString()).isEqualTo(masked(src));
        assertThat(item.get("counterpartyMasked").asString()).isEqualTo(masked(dst));
        assertThat(item.get("read").asBoolean()).isFalse();
        assertThat(body).doesNotContain(src.number(), dst.number());

        String receiver = body(dst.owner(), "/notifications");
        JsonNode credit = mapper.readTree(receiver).get("items").get(0);
        assertThat(credit.get("direction").asString()).isEqualTo("CREDIT");
        assertThat(credit.get("balanceAfter").asString()).isEqualTo("500000");
        assertThat(credit.get("note").asString()).isEqualTo("tien com");
        // số dư của người chuyển không xuất hiện ở phía người nhận
        assertThat(receiver).doesNotContain("1500000", src.number(), dst.number());
    }

    @Test
    void absentBalanceAndNoteAreExplicitNulls() throws Exception {
        UUID ref = send(1_000, null);
        jdbc.sql("UPDATE notification SET balance_after = NULL WHERE transfer_id = :t")
                .param("t", ref)
                .update();

        assertThat(body(src.owner(), "/notifications"))
                .contains("\"balanceAfter\":null", "\"note\":null");
    }

    @Test
    void emptyListKeepsItemsAndZeroCount() throws Exception {
        JsonNode json = mapper.readTree(body(fx.user(), "/notifications"));

        assertThat(json.get("items").isArray()).isTrue();
        assertThat(json.get("items").size()).isZero();
        assertThat(json.get("unreadCount").asInt()).isZero();
    }

    @Test
    void paginatesNewestFirst() throws Exception {
        UUID first = send(1_000, "1");
        UUID second = send(2_000, "2");
        UUID third = send(3_000, "3");

        JsonNode page0 = mapper.readTree(body(src.owner(), "/notifications?size=2"));
        JsonNode page1 = mapper.readTree(body(src.owner(), "/notifications?size=2&page=1"));

        assertThat(page0.get("hasNext").asBoolean()).isTrue();
        assertThat(page0.get("unreadCount").asInt()).isEqualTo(3);
        assertThat(page0.get("items").get(0).get("transferRef").asString())
                .isEqualTo(third.toString());
        assertThat(page0.get("items").get(1).get("transferRef").asString())
                .isEqualTo(second.toString());
        assertThat(page1.get("hasNext").asBoolean()).isFalse();
        assertThat(page1.get("items").size()).isEqualTo(1);
        assertThat(page1.get("items").get(0).get("transferRef").asString())
                .isEqualTo(first.toString());
    }

    @Test
    void marksOneThenAllAsReadIdempotently() throws Exception {
        send(1_000, null);
        send(2_000, null);
        String id =
                mapper.readTree(body(src.owner(), "/notifications"))
                        .get("items")
                        .get(0)
                        .get("id")
                        .asString();

        assertThat(post(src.owner(), "/notifications/" + id + "/read")).isEqualTo(204);
        var firstReadAt = readAt(id);
        assertThat(post(src.owner(), "/notifications/" + id + "/read")).isEqualTo(204);
        assertThat(readAt(id)).isEqualTo(firstReadAt);
        assertThat(unread(src.owner())).isEqualTo(1);

        assertThat(post(src.owner(), "/notifications/read-all")).isEqualTo(204);
        assertThat(unread(src.owner())).isZero();
        assertThat(readAt(id)).isEqualTo(firstReadAt);
        // read-all không đụng thông báo của người khác
        assertThat(unread(dst.owner())).isEqualTo(2);
    }

    @Test
    void anotherUserCannotSeeOrMarkANotification() throws Exception {
        send(1_000, null);
        String id =
                mapper.readTree(body(src.owner(), "/notifications"))
                        .get("items")
                        .get(0)
                        .get("id")
                        .asString();

        for (String role : new String[] {"CUSTOMER", "ADMIN"}) {
            UUID intruder = fx.user();
            var res = postResult(intruder, role, "/notifications/" + id + "/read");
            assertThat(res.getResponse().getStatus()).isEqualTo(404);
            assertThat(res.getResponse().getContentAsString()).contains("NOTIFICATION_NOT_FOUND");
            assertThat(get(intruder, role, "/notifications").getResponse().getContentAsString())
                    .contains("\"items\":[]");
        }
        assertThat(unread(src.owner())).isEqualTo(1);
        assertThat(post(src.owner(), "/notifications/" + UUID.randomUUID() + "/read"))
                .isEqualTo(404);
    }

    @Test
    void rejectsAnonymousAndMalformedInput() throws Exception {
        for (var req :
                new org.springframework.test.web.servlet.RequestBuilder[] {
                    MockMvcRequestBuilders.get("/notifications"),
                    MockMvcRequestBuilders.post("/notifications/read-all"),
                    MockMvcRequestBuilders.post("/notifications/" + UUID.randomUUID() + "/read")
                }) {
            assertThat(mvc.perform(req).andReturn().getResponse().getStatus()).isEqualTo(401);
        }
        for (String query : new String[] {"page=-1", "page=100001", "size=0", "size=101"}) {
            var res = get(src.owner(), "CUSTOMER", "/notifications?" + query);
            assertThat(res.getResponse().getStatus()).as(query).isEqualTo(400);
            assertThat(res.getResponse().getContentAsString()).contains("VALIDATION_ERROR");
        }
        for (String id : new String[] {"abc", "1' OR '1'='1", "<script>", "1-1-1-1-1"}) {
            var res =
                    mvc.perform(
                                    MockMvcRequestBuilders.post("/notifications/{id}/read", id)
                                            .header(
                                                    "Authorization",
                                                    TestTokens.bearer(src.owner(), "CUSTOMER")))
                            .andReturn();
            assertThat(res.getResponse().getStatus()).as(id).isEqualTo(400);
            assertThat(res.getResponse().getContentAsString())
                    .contains("VALIDATION_ERROR")
                    .doesNotContain("script");
        }
    }

    private UUID send(long amount, String note) {
        UUID ref = transfer(service, src, dst, amount, note).view().transferRef();
        awaitRows(jdbc, ref, 2);
        return ref;
    }

    private MvcResult get(UUID user, String role, String path) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.get(path)
                                .header("Authorization", TestTokens.bearer(user, role)))
                .andReturn();
    }

    private String body(UUID user, String path) throws Exception {
        var res = get(user, "CUSTOMER", path).getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        return res.getContentAsString();
    }

    private MvcResult postResult(UUID user, String role, String path) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.post(path)
                                .header("Authorization", TestTokens.bearer(user, role)))
                .andReturn();
    }

    private int post(UUID user, String path) throws Exception {
        return postResult(user, "CUSTOMER", path).getResponse().getStatus();
    }

    private int unread(UUID user) throws Exception {
        return mapper.readTree(body(user, "/notifications")).get("unreadCount").asInt();
    }

    private Object readAt(String id) {
        return jdbc.sql("SELECT read_at FROM notification WHERE id = :id")
                .param("id", UUID.fromString(id))
                .query(java.sql.Timestamp.class)
                .single();
    }
}
