package cn.iocoder.yudao.module.tk.service.tiktoktcm;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAccountPageReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAccountRespVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;

public interface TkTiktokTtoTcmAccountService {

    PageResult<TkTiktokTtoTcmAccountRespVO> getPage(TkTiktokTtoTcmAccountPageReqVO reqVO);

    void unbind(Long id);

    TkTiktokTtoTcmAccountDO getAuthorizedAccount(Long companyId);

    String getValidAccessToken(Long accountId);

    TkTiktokTtoTcmAccountDO getAccount(Long id);
}

