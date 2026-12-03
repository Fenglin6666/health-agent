package com.health.user.account;

import com.health.user.api.ApiException;

import java.util.regex.Pattern;

/**
 * 收货信息的读写与校验。校验放在这一处，接口层与将来的下单流程用同一套规则。
 */
public class AddressService {

    /** 大陆手机号：11 位、1 开头、第二位 3-9。 */
    private static final Pattern MOBILE = Pattern.compile("^1[3-9]\\d{9}$");

    private final AddressRepository addresses;

    public AddressService(AddressRepository addresses) {
        this.addresses = addresses;
    }

    /**
     * 读这个账号的收货信息。
     *
     * @throws ApiException 404：还没存过
     */
    public Address read(String accountId) {
        return addresses.findByAccount(accountId)
                .orElseThrow(() -> ApiException.notFound("还没有填写收货地址"));
    }

    /**
     * 存或改。同一个账号第二次保存是覆盖。
     *
     * @throws ApiException 400：字段为空、超长、手机号格式不对
     */
    public Address save(String accountId, Address draft) {
        Address clean = validate(accountId, draft);
        addresses.save(clean);
        return clean;
    }

    private static Address validate(String accountId, Address draft) {
        String recipient = require(draft.recipient(), "收货人不能为空", 64, "收货人最多 64 个字");
        String region = require(draft.region(), "请填写省市区", 128, "省市区最多 128 个字");
        String detail = require(draft.detail(), "详细地址不能为空", 255, "详细地址最多 255 个字");
        String phone = draft.phone() == null ? "" : draft.phone().trim();
        if (!MOBILE.matcher(phone).matches()) {
            throw ApiException.badRequest("手机号格式不正确");
        }
        return new Address(accountId, recipient, phone, region, detail);
    }

    private static String require(String value, String blankMessage, int maxLength, String tooLongMessage) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty()) {
            throw ApiException.badRequest(blankMessage);
        }
        if (trimmed.length() > maxLength) {
            throw ApiException.badRequest(tooLongMessage);
        }
        return trimmed;
    }
}
