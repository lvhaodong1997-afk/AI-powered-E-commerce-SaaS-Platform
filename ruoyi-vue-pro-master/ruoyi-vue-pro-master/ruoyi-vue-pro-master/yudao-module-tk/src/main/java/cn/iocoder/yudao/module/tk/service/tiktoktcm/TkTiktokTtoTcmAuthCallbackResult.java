package cn.iocoder.yudao.module.tk.service.tiktoktcm;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class TkTiktokTtoTcmAuthCallbackResult {
    private boolean success;
    private String message;

    public static TkTiktokTtoTcmAuthCallbackResult of(boolean success, String message) {
        return new TkTiktokTtoTcmAuthCallbackResult(success, message);
    }
}
