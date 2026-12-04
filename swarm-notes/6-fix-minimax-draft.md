# Issue #6 — MiniMax-M4 修复初稿与采纳记录（Agent-Fix）

## 给 M4 的输入（短 prompt 要点）

- 类：`HarnessPreviewService.preview(...)`；现状签名：`resolveProvider(clientKind)`、`launchOptions.liveCatalog(workspaceId, provider)`（非 Qoder 恒 null）、循环内 `liveCatalog==null → MODEL_CATALOG_UNAVAILABLE`、override 走 `find` 校验、无 override 走 `newestMatch(catalog, family)` 族匹配。
- 已有静态口径：`ExecutorLaunchOptionsService.isClaudeFamily(provider)`、`claudeModels()`（MiniMax-M4 / MiniMax-M3.1-Flash）、`MINIMAX_DEFAULT_MODEL="MiniMax-M4"`、`ProviderModelCatalogItemVO(id, name)`。
- 期望：Qoder 逐字不变；Claude 用静态清单构造等价目录参与校验，无 override 时不走族匹配（模板族 GLM/DeepSeek 前缀必然匹配不上 MiniMax）而选默认 MiniMax-M4、source="STATIC_CATALOG"，override 清单外仍报 MODEL_OVERRIDE_UNAVAILABLE；未知 provider 保持现状。

## M4 产码（原文要点）

```java
// preview()：统一解析有效目录，并标记 Claude 静态目录。
String provider = ExecutorLaunchOptionsService.resolveProvider(clientKind);
ProviderModelCatalogVO liveCatalog = resolveCatalog(workspaceId, provider);
boolean staticCatalog = ExecutorLaunchOptionsService.isClaudeFamily(provider);

// 无 override 分支插入：
} else if (staticCatalog) {
    selected = ExecutorLaunchOptionsService.MINIMAX_DEFAULT_MODEL;
    source = "STATIC_CATALOG";
} else {
    selected = newestMatch(liveCatalog, family);
}

// Claude 使用静态清单；Qoder 与未知 provider 仍走实时目录。
private ProviderModelCatalogVO resolveCatalog(String workspaceId, String provider) {
    if (!ExecutorLaunchOptionsService.isClaudeFamily(provider)) {
        return launchOptions.liveCatalog(workspaceId, provider);
    }
    ProviderModelCatalogVO catalog = new ProviderModelCatalogVO();
    catalog.setProvider("claude");
    catalog.setModels(ExecutorLaunchOptionsService.claudeModels().stream()
            .map(option -> new ProviderModelCatalogItemVO(option.getValue(), option.getLabel()))
            .collect(java.util.stream.Collectors.toList()));
    return catalog;
}
```

## 采纳与修改（执行 Agent 裁决）

采纳：整体结构——`resolveCatalog` 私有方法 + `staticCatalog` 标记 + 无 override 时选静态默认模型 + source="STATIC_CATALOG"；override 校验路径不动。

按真实代码修正的差异（M4 按签名描述产码、未见源码，以下为审校修正）：
1. **类型错误**：M4 把 `selected = MINIMAX_DEFAULT_MODEL`（String）赋给 `ProviderModelCatalogItemVO selected`，编译不过。改为 `selected = find(catalog, MINIMAX_DEFAULT_MODEL)`，取回带 label 的目录项；万一静态清单缺默认模型则按现有语义报 MODEL_UNAVAILABLE。
2. **签名类型**：`resolveCatalog(String workspaceId, ...)` 应为 `long workspaceId`（与 `liveCatalog(long, String)` 一致）。
3. **provider 字面量**：M4 写死 `"claude"`，改为直接用入参 `provider`（调用方已由 resolveProvider 归一），避免常量漂移。
4. **变量命名**：M4 沿用变量名 `liveCatalog` 指代有效目录，语义误导；落盘改名 `effectiveCatalog`。注意不能用 `catalog`——本类已有字段 `HarnessTemplateCatalog catalog`，同名局部变量会遮蔽字段导致 `catalog.manifest()` 等调用编译失败（首轮构建前自检发现并改名）。
5. **`.collect(Collectors.toList())` 改 `.toList()`**：与本类既有风格一致（Java 16+，类内多处已用 `.toList()`）。
6. 附带更新类头注释：注明 Claude 家族用静态清单、与启动选项同一口径（原注释只写「实时模型目录」已不准确）。
7. override 清单外冲突的文案按目录类型区分（静态时写「不在静态目录中」），冲突代码 MODEL_OVERRIDE_UNAVAILABLE 与 Qoder 路径文案均不变。
