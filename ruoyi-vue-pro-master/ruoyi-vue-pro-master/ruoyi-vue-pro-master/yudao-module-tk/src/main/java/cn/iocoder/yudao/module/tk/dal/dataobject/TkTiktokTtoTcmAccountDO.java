package cn.iocoder.yudao.module.tk.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.*;

import java.time.LocalDateTime;

@TableName("tk_tiktok_tto_tcm_account")
@KeySequence("tk_tiktok_tto_tcm_account_seq")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TkTiktokTtoTcmAccountDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long companyId;
    private String ttoTcmAccountId;
    private String ttoTcmAccountIds;
    private String advertiserIds;
    private String displayName;
    private String scopes;
    private String accessTokenCipher;
    private String tokenStatus;
    private String authStatus;
    private LocalDateTime lastAuthTime;
    private String failReason;
    private Integer status;
}
