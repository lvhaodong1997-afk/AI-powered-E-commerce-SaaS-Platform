package cn.iocoder.yudao.module.tk.service.reference;

public interface TkReferenceVideoContentService {

    String SOURCE_FAILURE = "真实对标视频内容解析失败：";

    TkReferenceVideoContent analyze(String sourceUrl);

    TkReferenceVideoContent analyze(String sourceUrl, Long libraryId);

    TkReferenceOpeningClip createOpeningClip(String sourceUrl, Integer startSecond, Integer endSecond,
                                             Long tenantId, Long companyId);

}
