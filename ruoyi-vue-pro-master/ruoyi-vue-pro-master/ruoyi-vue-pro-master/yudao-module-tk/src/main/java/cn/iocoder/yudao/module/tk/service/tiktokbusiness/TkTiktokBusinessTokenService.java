package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

public interface TkTiktokBusinessTokenService {

    String getValidAccessToken(Long accountId);

    String forceRefreshAccessToken(Long accountId);

    int refreshExpiringAuthorizedAccounts(int limit);
}
