package com.aliyun.autowonder.setting;

import com.aliyun.autowonder.ai.provider.AiSettingKeys;
import com.aliyun.autowonder.ai.provider.ModelProviderPreset;
import com.aliyun.autowonder.im.PlatformImChannelConfigService;

import com.aliyun.autowonder.common.error.BizException;
import com.aliyun.autowonder.common.error.ErrorCode;
import com.aliyun.autowonder.json.JSON;
import com.aliyun.autowonder.security.crypto.SecretCrypto;
import com.aliyun.autowonder.setting.dto.SettingVO;
import com.aliyun.autowonder.setting.dto.UpdateSettingsRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
public class SystemSettingService {

    private static final Set<String> VALID_GROUPS = Set.of("AI", "STORAGE", "NOTIFY", "DEFAULTS", "SYSTEM");
    private static final Set<String> AI_WIRE_PROTOCOLS = Set.of("anthropic", "openai");
    private static final Set<String> AI_AUTH_MODES = Set.of("auth_token", "api_key");
    private static final Set<String> AI_BOOLEANS = Set.of("true", "false");
    private static final Set<String> AI_PLAN_REGIONS = Set.of("cn", "global", "custom");
    private static final Set<String> AI_BILLING_CYCLES = Set.of("MONTHLY", "YEARLY");
    private static final Set<String> AI_USAGE_SEMANTICS = Set.of("remaining", "consumed");
    private static final Set<String> AI_SECRET_KEYS = Set.of(AiSettingKeys.API_KEY, AiSettingKeys.MINIMAX_PLAN_API_KEY);

    private final SystemSettingDao settingDao;
    private final SecretCrypto secretCrypto;
    private final PlatformImChannelConfigService imConfigs;

    public SystemSettingService(SystemSettingDao settingDao, SecretCrypto secretCrypto,
            PlatformImChannelConfigService imConfigs) {
        this.settingDao = settingDao;
        this.secretCrypto = secretCrypto;
        this.imConfigs = imConfigs;
    }

    public List<SettingVO> listByGroup(String group, long tenantId) {
        validateGroup(group);
        List<SettingVO> result = new ArrayList<>();
        for (SystemSettingDO s : settingDao.listByGroup(tenantId, group)) {
            if (!"NOTIFY".equals(group) || allowedNotifyKey(s.getSettingKey())) result.add(toVO(s));
        }
        return result;
    }

    @Transactional
    public void updateGroup(String group, UpdateSettingsRequest req, long tenantId, long userId) {
        validateGroup(group);
        if (req.getItems() == null || req.getItems().isEmpty()) {
            return;
        }
        for (UpdateSettingsRequest.SettingItem item : req.getItems()) {
            if ("NOTIFY".equals(group) && !allowedNotifyKey(item.getKey())) {
                throw BizException.keyed(ErrorCode.PARAM_INVALID, "setting.selected_im_channel_required", new Object[0], "项目通知必须使用平台选择的 IM 渠道");
            }
            if (AiSettingKeys.GROUP_AI.equals(group)) {
                validateAiSettingItem(item);
            }
        }
        for (UpdateSettingsRequest.SettingItem item : req.getItems()) {
            SystemSettingDO existing = settingDao.findByUk(tenantId, group, item.getKey());
            if (existing == null) {
                SystemSettingDO s = new SystemSettingDO();
                s.setTenantId(tenantId);
                s.setSettingGroup(group);
                s.setSettingKey(item.getKey());
                if (item.isSecret()) {
                    s.setIsSecret(1);
                    s.setCredentialRef(secretCrypto.encrypt(item.getValueJson()));
                    s.setValueJson(null);
                } else {
                    s.setIsSecret(0);
                    s.setValueJson(normalizeValueJson(item.getValueJson()));
                }
                s.setCreatorId(userId);
                s.setModifierId(userId);
                settingDao.insert(s);
            } else {
                String valueJson;
                String credentialRef;
                int isSecret;
                if (item.isSecret()) {
                    isSecret = 1;
                    credentialRef = secretCrypto.encrypt(item.getValueJson());
                    valueJson = null;
                } else {
                    isSecret = 0;
                    valueJson = normalizeValueJson(item.getValueJson());
                    credentialRef = null;
                }
                settingDao.update(existing.getId(), tenantId, valueJson, isSecret, credentialRef, userId);
            }
        }
    }

    public String getDecryptedValue(String group, String key, long tenantId) {
        validateGroup(group);
        SystemSettingDO s = settingDao.findByUk(tenantId, group, key);
        if (s == null) {
            return null;
        }
        if (s.getIsSecret() == 1) {
            return secretCrypto.decrypt(s.getCredentialRef());
        }
        return s.getValueJson();
    }

    private boolean allowedNotifyKey(String key) {
        String selected = imConfigs.selectedProvider().toLowerCase(java.util.Locale.ROOT);
        return key != null && (!(key.startsWith("dingtalk_") || key.startsWith("feishu_")) || key.startsWith(selected + "_"));
    }

    private void validateAiSettingItem(UpdateSettingsRequest.SettingItem item) {
        String key = item.getKey();
        if (key == null || key.isBlank()) {
            throw BizException.keyed(ErrorCode.PARAM_INVALID, "setting.ai.value_invalid",
                    new Object[]{""}, "AI 设置项不合法");
        }
        if (AI_SECRET_KEYS.contains(key)) {
            if (!item.isSecret()) {
                throw BizException.keyed(ErrorCode.PARAM_INVALID, "setting.ai.secret_required",
                        new Object[]{key}, "AI 设置项 " + key + " 必须作为密钥保存");
            }
            if (item.getValueJson() == null || item.getValueJson().isBlank()) {
                throw invalidAiValue(key);
            }
            return;
        }
        String value = AiSettingKeys.unwrapNonBlank(item.getValueJson());
        if (value == null) {
            return;
        }
        boolean valid = switch (key) {
            case AiSettingKeys.PROVIDER -> ModelProviderPreset.forId(value) != null
                    && ModelProviderPreset.forId(value).id().equals(value);
            case AiSettingKeys.WIRE_PROTOCOL -> AI_WIRE_PROTOCOLS.contains(value);
            case AiSettingKeys.BASE_URL, AiSettingKeys.MINIMAX_PLAN_REMAINS_URL ->
                    ModelProviderPreset.isValidHttpUrl(value);
            case AiSettingKeys.DEFAULT_MODEL -> ModelProviderPreset.isValidModelId(value);
            case AiSettingKeys.CUSTOM_MODELS -> isValidCustomModels(value);
            case AiSettingKeys.AUTH_MODE -> AI_AUTH_MODES.contains(value);
            case AiSettingKeys.REQUEST_TIMEOUT_SECONDS -> isIntInRange(value, 30, 3600);
            case AiSettingKeys.MINIMAX_PLAN_ENABLED -> AI_BOOLEANS.contains(value);
            case AiSettingKeys.MINIMAX_PLAN_REGION -> AI_PLAN_REGIONS.contains(value);
            case AiSettingKeys.MINIMAX_PLAN_TIER -> value.length() <= 64;
            case AiSettingKeys.MINIMAX_PLAN_BILLING_CYCLE -> AI_BILLING_CYCLES.contains(value);
            case AiSettingKeys.MINIMAX_PLAN_EXPIRES_AT -> isValidIsoDate(value);
            case AiSettingKeys.MINIMAX_PLAN_USAGE_SEMANTICS -> AI_USAGE_SEMANTICS.contains(value);
            case AiSettingKeys.MINIMAX_PLAN_CACHE_TTL_SECONDS -> isIntInRange(value, 15, 600);
            default -> true;
        };
        if (!valid) {
            throw invalidAiValue(key);
        }
    }

    private static BizException invalidAiValue(String key) {
        return BizException.keyed(ErrorCode.PARAM_INVALID, "setting.ai.value_invalid",
                new Object[]{key}, "AI 设置项 " + key + " 取值不合法");
    }

    private static boolean isValidCustomModels(String value) {
        String[] parts = value.split(",", -1);
        for (String part : parts) {
            if (!ModelProviderPreset.isValidModelId(part.trim())) {
                return false;
            }
        }
        return parts.length > 0;
    }

    private static boolean isIntInRange(String value, int min, int max) {
        try {
            int parsed = Integer.parseInt(value);
            return parsed >= min && parsed <= max;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static boolean isValidIsoDate(String value) {
        if (!value.matches("\\d{4}-\\d{2}-\\d{2}")) {
            return false;
        }
        try {
            LocalDate.parse(value);
            return true;
        } catch (DateTimeParseException ignored) {
            return false;
        }
    }

    static String normalizeValueJson(String valueJson) {
        if (valueJson == null || valueJson.isBlank()) {
            return null;
        }
        try {
            JSON.parse(valueJson);
            return valueJson;
        } catch (RuntimeException ignored) {
            return JSON.toJSONString(valueJson);
        }
    }

    private void validateGroup(String group) {
        if (!VALID_GROUPS.contains(group)) {
            throw new BizException(ErrorCode.SETTING_GROUP_INVALID);
        }
    }

    private SettingVO toVO(SystemSettingDO s) {
        SettingVO vo = new SettingVO();
        vo.setId(s.getId());
        vo.setGroup(s.getSettingGroup());
        vo.setKey(s.getSettingKey());
        vo.setSecret(s.getIsSecret() == 1);
        if (s.getIsSecret() == 1) {
            vo.setValueJson(secretCrypto.mask(s.getCredentialRef()));
        } else {
            vo.setValueJson(s.getValueJson());
        }
        return vo;
    }
}
