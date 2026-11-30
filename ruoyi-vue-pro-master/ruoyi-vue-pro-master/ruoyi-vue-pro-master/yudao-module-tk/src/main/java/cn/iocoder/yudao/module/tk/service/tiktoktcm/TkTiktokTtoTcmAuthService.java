package cn.iocoder.yudao.module.tk.service.tiktoktcm;

import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAuthRedirectReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAuthRedirectRespVO;

public interface TkTiktokTtoTcmAuthService {

    TkTiktokTtoTcmAuthRedirectRespVO createRedirectUrl(TkTiktokTtoTcmAuthRedirectReqVO reqVO);

    TkTiktokTtoTcmAuthCallbackResult handleCallback(String code, String authCode, String state,
                                                    String error, String errorDescription);
}
