package vn.mini.bank.transfer.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

record PageResponse<T>(
        // Trang rỗng vẫn phải có "items": [] (DD API-04), khác mặc định non_empty.
        @JsonInclude(JsonInclude.Include.ALWAYS) List<T> items,
        int page,
        int size,
        boolean hasNext) {}
