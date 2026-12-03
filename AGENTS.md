# 全局接入

本机技能库与工具都在 `E:\XioYim\Config\` 下：技能 `E:\XioYim\Config\Skill\`（单主 SKILL.md + references 各卷），工具 `E:\XioYim\Config\Tool\`（脚本 + 审计工具集）。

0. **游戏类任务先分诊（用户2026-11-22拍板）**：涉及"游戏"先判类型——MC mod / Forge / NeoForge / Fabric / lang / tooltip → 技能 `minecraft`；Android 成品 APK / 解包 / 门禁 / 激活码 / 存档 / 管理器 → 技能 `game`。判不准直接问，不许默认按 MC 走。Android 游戏**整体豁免**测试角色与自动落盘规则，见 `E:\XioYim\Config\Skill\references\game\references\12-记录与落盘规则.md`。
1. **会话第一件事：读 `E:\XioYim\Config\Skill\SKILL.md`**——全场唯一主技能（原 `global-rules`），内含全局规则与全场技能引导表。不依赖客户端技能机制，任何环境都按这个绝对路径读。
2. 要派任务 / 验报告 / 多线 / 收工落盘 / 写测试清单：读 `E:\XioYim\Config\Skill\references\minecraft\协作衔接\协作流程总览.md`（12 个细节卷与本文件同目录）。
3. 项目会话：读 `#<项目根目录名>\记忆与注意事项\项目记忆.md`（项目唯一入口）；没有 `#<项目根目录名>\` = 项目未接入，按 `E:\XioYim\Config\Skill\references\minecraft\总览.md` 第六节「项目文档布局」处理（游戏类读 `GAMES\<游戏>\GAME.md`）。
4. 读待办事项 HTML 一律走 `E:\XioYim\Config\Tool\html2text.ps1`，不直接读原文件。
5. **lang 颜色强制检查（MC 类）：§ 颜色不跨 `%s` 等占位符；后续每段（括号/单位/标点/后半句）必须重写应有色码，如 `%s§e` / `%s§7`，中英文逐键核对；JSON/占位符检查通过不能代替颜色检查。** 细则见 `E:\XioYim\Config\Skill\references\minecraft\references\语言翻译.md`。
6. **测试角色默认（MC 类）：测试相关任务未另指定角色时，默认作为测试辅助 AI，必须加载并严格遵循 `E:\XioYim\Config\Skill\references\minecraft\协作衔接\11-testing.md`；收到测试辅助 AI 编写的查询任务时，默认切换为查询辅助 AI，查实并报告，不擅自修复。** 用户明确指定的角色与范围优先。**Android 成品游戏整体豁免本条。**
7. **日志与测试关联（MC 类）：每条新日志标题必须带`【项目缩写+MC版本-四位流水】`编号，如`【HD1.20.1-0001】`；测试每项必须显式关联日志编号/标题/绝对路径，并保留源码来源处。旧e号保留不重编。** 细则见 `E:\XioYim\Config\Skill\references\minecraft\总览.md` 第六节及 `...\minecraft\协作衔接\11-testing.md`。Android 游戏不自动写日志/测试清单。
