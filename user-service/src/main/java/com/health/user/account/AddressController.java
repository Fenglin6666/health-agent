package com.health.user.account;

import com.health.user.auth.BearerToken;
import com.health.user.auth.TokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 我的收货地址。没有账号标识入参——是谁只从令牌来，所以改不了别人的地址。
 */
@RestController
@RequestMapping("/me/address")
public class AddressController {

    private static final Logger log = LoggerFactory.getLogger(AddressController.class);

    private final AddressService addresses;
    private final TokenService tokens;

    public AddressController(AddressService addresses, TokenService tokens) {
        this.addresses = addresses;
        this.tokens = tokens;
    }

    public record AddressBody(String recipient, String phone, String region, String detail) {
    }

    @GetMapping
    public Map<String, Object> read(@RequestHeader(value = "Authorization", required = false) String auth) {
        return body(addresses.read(tokens.authenticate(BearerToken.extract(auth))));
    }

    @PutMapping
    public Map<String, Object> save(@RequestHeader(value = "Authorization", required = false) String auth,
                                    @RequestBody AddressBody req) {
        String accountId = tokens.authenticate(BearerToken.extract(auth));
        Address saved = addresses.save(accountId,
                new Address(accountId, req.recipient(), req.phone(), req.region(), req.detail()));
        // 边界打一次，只带账号：手机号与详址都不是能进日志的东西
        log.info("address saved account={}", accountId);
        return body(saved);
    }

    private static Map<String, Object> body(Address address) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("recipient", address.recipient());
        out.put("phone", address.phone());
        out.put("region", address.region());
        out.put("detail", address.detail());
        return out;
    }
}
