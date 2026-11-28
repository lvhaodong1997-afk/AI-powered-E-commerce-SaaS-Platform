package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAuthRedirectReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAuthRedirectRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessUrlPropertyRespVO;

public interface TkTiktokBusinessAuthService {

    TkTiktokBusinessAuthRedirectRespVO createRedirectUrl(TkTiktokBusinessAuthRedirectReqVO reqVO);

    TkTiktokBusinessAuthCallbackResult handleCallback(String code, String authCode, String state,
                                                      String error, String errorDescription);

    TkTiktokBusinessUrlPropertyRespVO getUrlPropertyGuide();
}
