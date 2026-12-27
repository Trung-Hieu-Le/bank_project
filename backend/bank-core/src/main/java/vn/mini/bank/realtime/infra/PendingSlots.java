package vn.mini.bank.realtime.infra;

import java.util.HashMap;
import java.util.Map;

/**
 * Chỗ cho kết nối chưa xác thực, có trần cho cả bản và cho từng IP (chống một máy chiếm hết). Đếm
 * và thêm là một bước nguyên tử.
 */
class PendingSlots {

    private final int max;
    private final int maxPerIp;
    private final Map<String, Integer> byIp = new HashMap<>();
    private int total;

    PendingSlots(int max, int maxPerIp) {
        this.max = max;
        this.maxPerIp = maxPerIp;
    }

    synchronized boolean tryAcquire(String ip) {
        if (total >= max || byIp.getOrDefault(ip, 0) >= maxPerIp) {
            return false;
        }
        total++;
        byIp.merge(ip, 1, Integer::sum);
        return true;
    }

    synchronized void release(String ip) {
        total--;
        byIp.computeIfPresent(ip, (key, count) -> count == 1 ? null : count - 1);
    }
}
