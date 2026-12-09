package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokTtoTcmAccountMapper;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmTokenCipher;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
@RequiredArgsConstructor
@Slf4j
public class TkTiktokOneJoinProbe {
    public enum Outcome {
        RECORDED_OFFICIAL, AUTH_REQUIRED, QUERY_UNAVAILABLE, CAMPAIGN_NOT_FOUND, SCAN_LIMIT, NO_PARTICIPATION_EVIDENCE
    }

    private final TkTiktokTtoTcmAccountMapper accounts;
    private final TkTiktokTtoTcmTokenCipher cipher;
    private final TkTiktokBusinessApiClient api;

    Outcome check(long tenant, long company, String invite) {
        try {
            return TenantUtils.execute(tenant, () -> {
                TkTiktokTtoTcmAccountDO brand = accounts.selectFirstAuthorized(company);
                if (brand == null || !Objects.equals(brand.getTenantId(), tenant)
                        || !Objects.equals(brand.getCompanyId(), company) || !Integer.valueOf(0).equals(brand.getStatus())
                        || StrUtil.hasBlank(brand.getTtoTcmAccountId(), brand.getAccessTokenCipher())) {
                    return Outcome.AUTH_REQUIRED;
                }
                String token = cipher.decryptForVerification(brand.getAccessTokenCipher());
                return inspect(api.listTcmCampaigns(token, brand.getTtoTcmAccountId()), invite);
            });
        } catch (RuntimeException ex) {
            log.warn("[check][TikTok One campaign lookup failed: {}]", ex.getClass().getSimpleName());
            return Outcome.QUERY_UNAVAILABLE;
        }
    }

    static Outcome inspect(JsonNode response, String invite) {
        if (response == null || !TkTiktokOneVerification.ok(response)) return Outcome.QUERY_UNAVAILABLE;
        JsonNode data = response.path("data");
        JsonNode campaigns = data.path("campaigns");
        if (!campaigns.isArray()) return Outcome.QUERY_UNAVAILABLE;
        for (JsonNode campaign : campaigns) {
            String link = campaign.path("invite_link").textValue();
            if (link != null && TkTiktokOneVerification.exactId(campaign.path("campaign_id")) != null) {
                try {
                    // An exact campaign/creator list match does not establish participation.
                    if (invite.equals(TkTiktokOneSavedInvites.clean(link))) return Outcome.NO_PARTICIPATION_EVIDENCE;
                } catch (IllegalArgumentException ignored) {
                    // Ignore an unsupported link instead of following it.
                }
            }
        }
        JsonNode total = data.path("page_info").path("total_page");
        return total.isIntegralNumber() && total.canConvertToInt() && total.asInt() <= 1 && total.asInt() >= 0
                ? Outcome.CAMPAIGN_NOT_FOUND : Outcome.SCAN_LIMIT;
    }
}
