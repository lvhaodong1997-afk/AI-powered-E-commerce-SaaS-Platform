package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokTtoTcmAccountMapper;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmTokenCipher;
import cn.hutool.crypto.digest.DigestUtil;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
@RequiredArgsConstructor
@Slf4j
class TkTiktokOneVerificationWorker {
    private static final int MAX_ATTEMPTS = 8;
    private static final int MAX_PAGES = 10;
    private static final String ELIGIBLE = " owner_key LIKE 'admin:%' AND kind='PUBLISH_AND_ATTACH'"
            + " AND state='PUBLISH_COMPLETE' AND COALESCE(post_ids,'')<>''"
            + " AND (tto_invite_hash IS NOT NULL OR tto_campaign_id IS NOT NULL)"
            + " AND tto_verify_attempts<" + MAX_ATTEMPTS
            + " AND (tto_verify_due IS NULL OR tto_verify_due<=NOW())";
    private final JdbcTemplate jdbc;
    private final TkTiktokTtoTcmAccountMapper accounts;
    private final TkTiktokTtoTcmTokenCipher cipher;
    private final TkTiktokBusinessApiClient api;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "tk-tto-verification");
        thread.setDaemon(true);
        return thread;
    });

    @Scheduled(initialDelay = 20000, fixedDelay = 30000)
    public void schedule() {
        if (executor.isShutdown() || !busy.compareAndSet(false, true)) return;
        executor.execute(() -> {
            try {
                verifyDue();
            } catch (RuntimeException ex) {
                log.warn("[schedule][TikTok One verification batch failed: {}]", ex.getClass().getSimpleName());
            } finally {
                busy.set(false);
            }
        });
    }

    @PreDestroy
    public void close() {
        executor.shutdownNow();
    }

    void verifyDue() {
        List<Work> due = jdbc.query("SELECT id,tenant_id,company_id,post_ids,tto_invite_hash,tto_campaign_id,"
                + "tto_verify_attempts FROM tk_business_submission WHERE" + ELIGIBLE
                + " ORDER BY tto_verify_due,created_at DESC LIMIT 4", (rs, n) -> new Work(rs.getString(1),
                rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7)));
        for (Work work : due) {
            int attempt = work.attempts + 1;
            int delay = attempt <= 3 ? 120 : 3600;
            if (jdbc.update("UPDATE tk_business_submission SET tto_verify_attempts=?,"
                            + " tto_verify_due=TIMESTAMPADD(SECOND, ?, NOW()) WHERE id=? AND tto_verify_attempts=? AND" + ELIGIBLE,
                    attempt, delay, work.id, work.attempts) != 1) continue;
            TkTiktokOneVerification.Result result;
            try {
                result = TenantUtils.execute(work.tenant, () -> lookup(work));
            } catch (RuntimeException ex) {
                result = unavailable("QUERY_UNAVAILABLE");
            }
            boolean settled = "ASSOCIATED".equals(result.getAssociation()) && ("NOT_CONFIGURED".equals(result.getAnchor())
                    || "APPROVED".equals(result.getAnchor()) || "REJECTED_BY_AUDIT".equals(result.getAnchor()));
            jdbc.update("UPDATE tk_business_submission SET tto_campaign_id=COALESCE(?,tto_campaign_id),"
                            + " tto_association_status=?,tto_anchor_status=?,tto_verified_at=NOW(),tto_verify_attempts=?"
                            + " WHERE id=? AND tenant_id=? AND company_id=? AND tto_verify_attempts=? AND post_ids=?",
                    result.getCampaignId(), result.getAssociation(), result.getAnchor(), settled ? MAX_ATTEMPTS : attempt,
                    work.id, work.tenant, work.company, attempt, work.posts);
        }
    }

    private TkTiktokOneVerification.Result lookup(Work work) {
        TkTiktokTtoTcmAccountDO brand = accounts.selectFirstAuthorized(work.company);
        if (brand == null || !Objects.equals(brand.getTenantId(), work.tenant)
                || !Objects.equals(brand.getCompanyId(), work.company) || !Integer.valueOf(0).equals(brand.getStatus())
                || brand.getTtoTcmAccountId() == null || brand.getAccessTokenCipher() == null) {
            return unavailable("AUTH_REQUIRED");
        }
        String token = cipher.decryptForVerification(brand.getAccessTokenCipher());
        String account = brand.getTtoTcmAccountId();
        JsonNode matched = null;
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode response = api.listTcmCampaigns(token, account, work.campaignId == null ? null :
                    Collections.singletonList(work.campaignId), null, page, 5);
            if (!TkTiktokOneVerification.ok(response) || !response.path("data").path("campaigns").isArray()) {
                return unavailable("QUERY_UNAVAILABLE");
            }
            JsonNode data = response.path("data");
            for (JsonNode campaign : data.path("campaigns")) {
                if (!matches(work, campaign)) continue;
                if (matched != null) return unavailable("AMBIGUOUS");
                matched = campaign;
            }
            JsonNode total = data.path("page_info").path("total_page");
            if (work.campaignId != null || (total.isIntegralNumber() && total.asInt() <= page)) break;
            if (!total.isIntegralNumber() || page == MAX_PAGES) return unavailable("SCAN_LIMIT");
        }
        if (matched == null) return unavailable("NOT_FOUND");
        TkTiktokOneVerification.Result result = TkTiktokOneVerification.evaluate(matched, work.posts);
        if (result.getAnchorId() == null) return result;
        String status;
        try {
            status = TkTiktokOneVerification.anchorStatus(api.getTcmAnchor(token, account, result.getAnchorId()), result.getAnchorId());
        } catch (RuntimeException ex) {
            status = "STATUS_UNAVAILABLE";
        }
        return new TkTiktokOneVerification.Result(result.getCampaignId(), result.getAssociation(), status, result.getAnchorId());
    }

    private static boolean matches(Work work, JsonNode campaign) {
        String candidate = TkTiktokOneVerification.exactId(campaign.path("campaign_id"));
        if (candidate == null) return false;
        if (work.campaignId != null) return work.campaignId.equals(candidate);
        if (work.inviteHash != null) {
            JsonNode invite = campaign.path("invite_link");
            return invite.isTextual() && work.inviteHash.equals(DigestUtil.sha256Hex(invite.asText()));
        }
        // Older submissions did not store the target. Do not infer it from an unrelated project.
        return false;
    }

    private static TkTiktokOneVerification.Result unavailable(String status) {
        return new TkTiktokOneVerification.Result(null, status, "UNKNOWN", null);
    }

    @RequiredArgsConstructor
    private static class Work {
        final String id;
        final long tenant, company;
        final String posts, inviteHash, campaignId;
        final int attempts;
    }
}
