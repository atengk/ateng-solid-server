package io.github.atengk.solid.ext.pay.support;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 支付金额字段统一序列化器：输出禁科学计数法的两位小数纯文本，对齐前端与 E2E 精确字符串金额契约。
 *
 * @author Ateng
 * @since 2026-12-18
 */
public class PayAmountStringSerializer extends JsonSerializer<BigDecimal> {

    @Override
    public void serialize(BigDecimal value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
        if (value == null) {
            gen.writeNull();
            return;
        }
        gen.writeString(value.setScale(2, RoundingMode.HALF_UP).toPlainString());
    }
}
