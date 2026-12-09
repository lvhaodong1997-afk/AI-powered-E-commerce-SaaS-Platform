package cn.iocoder.yudao.module.tk.service.upload;

import cn.iocoder.yudao.module.tk.dal.dataobject.TkUploadSessionDO;

import java.time.LocalDateTime;

public final class TkUploadSessionAccessPolicy {

    public static final String TTO_MULTIPART = "tto-oss";

    private TkUploadSessionAccessPolicy() {
    }

    public static boolean canAccess(TkUploadSessionDO session, LocalDateTime now) {
        return session != null
                && !TTO_MULTIPART.equals(session.getStorageMode())
                && session.getExpiresAt() != null
                && session.getExpiresAt().isAfter(now)
                && "UPLOADING".equalsIgnoreCase(session.getStatus());
    }

    public static boolean canAccessCompleted(TkUploadSessionDO session, LocalDateTime now) {
        return session != null && !TTO_MULTIPART.equals(session.getStorageMode())
                && "COMPLETED".equalsIgnoreCase(session.getStatus());
    }
}
