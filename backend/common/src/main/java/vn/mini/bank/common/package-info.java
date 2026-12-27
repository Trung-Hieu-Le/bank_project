/**
 * Thư viện dùng chung (error model, correlation-id, masking). Khai báo là module {@code OPEN} để
 * các module nghiệp vụ dùng được các package con mà không vi phạm kiểm tra ranh giới của Modulith.
 */
@ApplicationModule(type = ApplicationModule.Type.OPEN)
package vn.mini.bank.common;

import org.springframework.modulith.ApplicationModule;
