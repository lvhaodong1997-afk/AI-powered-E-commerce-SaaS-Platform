package cn.iocoder.yudao.module.tk.service.tiktok;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.service.config.TkApiKeyConfigService;
import org.springframework.stereotype.Service;

@Service
public class TkTiktokChannelService {

    public static final String A = "A";
    public static final String B = "B";
    public static final String B_PROVIDER = "TIKTOK_B";

    private final TkApiKeyConfigService configService;

    public TkTiktokChannelService(TkApiKeyConfigService configService) {
        this.configService = configService;
    }

    public String newAuthorizationChannel() {
        return stored(globalConfig(configService, TkTiktokApiClient.PROVIDER, "new-authorization-channel"));
    }

    static String globalConfig(TkApiKeyConfigService config, String provider, String key) {
        return TenantUtils.executeIgnore(() -> config.getValue(provider, key));
    }

    public static String stored(String channel) {
        if (StrUtil.isBlank(channel) || A.equals(channel)) {
            return A;
        }
        if (B.equals(channel)) {
            return B;
        }
        throw new IllegalStateException("Invalid TikTok channel configuration");
    }

    public static TkTiktokApiClient client(TkTiktokApiClient legacy, String channel) {
        return A.equals(stored(channel)) ? legacy : legacy.forChannel(channel);
    }
}
