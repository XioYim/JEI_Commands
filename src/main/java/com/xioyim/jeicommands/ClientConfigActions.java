package com.xioyim.jeicommands;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import javax.annotation.Nullable;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * {@code /jeic} 的客户端侧扩展表 —— "不是配置项"的东西（导出动作、picker 入口）挂这里。
 *
 * <p><b>为什么不照配置条目那样直接挂 {@link Configs}：</b>Configs 是公共类（服务端 init 会加载它的
 * 静态表），而这些动作指向 {@link ClientExportCommand}（{@code @OnlyIn(CLIENT)}、import mezz.jei）——
 * 在静态初始化里建方法引用会把客户端类拉上专服（违反 T4）。所以动作与界面扩展只允许从客户端侧引用。
 */
final class ClientConfigActions {

    private ClientConfigActions() {}

    /** 动作结果：message 上面板状态行；clipboard 非空则自动复制；error = 失败（红字）。 */
    record ActionResult(Component message, @Nullable String clipboard, boolean error) {

        static ActionResult ok(Component message, String clipboard) {
            return new ActionResult(message, clipboard, false);
        }

        static ActionResult fail(Component message) {
            return new ActionResult(message, null, true);
        }
    }

    /** 一个动作：id 决定 lang 键 {@code jei_commands.config.action.<id>}（{@code .tip} 为悬浮提示）。 */
    record Action(String id, Supplier<ActionResult> perform) {}

    /** picker 式添加：为该条目打开一个选择屏，选中项回给 onSelect。 */
    interface PickerFactory {
        Screen create(Screen parent, Consumer<String> onSelect);
    }

    /** 某分组要显示的动作（空表 = 纯配置组）。 */
    static List<Action> forGroup(String defId) {
        if (!"tools".equals(defId)) return List.of();
        return List.of(
                new Action("export_fuel",       () -> from(ClientExportCommand.exportFuelCore())),
                new Action("export_lang",       () -> from(ClientExportCommand.exportLangCore())),
                new Action("export_missingkey", () -> from(ClientExportCommand.exportMissingKeyCore())),
                new Action("export_effects",    () -> from(ClientExportCommand.exportEffectsCore()))
        );
    }

    private static ActionResult from(ClientExportCommand.ExportOutcome o) {
        if (o.error() != null) return ActionResult.fail(o.error());
        return ActionResult.ok(
                Component.translatable("jei_commands.config.status.exported", o.count()),
                o.path().toString());
    }

    /** 该条目有没有 picker 式添加（有则 [＋添加] 打开选择屏，而不是加空行）。 */
    @Nullable
    static PickerFactory pickerFor(String entryId) {
        if ("jeed_effect.hidden".equals(entryId)) return EffectPickerScreen::new;
        return null;
    }
}
