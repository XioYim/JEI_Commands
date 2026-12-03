package com.xioyim.jeicommands.mixin;

import com.xioyim.jeicommands.MixinGateReport;
import net.minecraftforge.fml.loading.FMLLoader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Set;

/**
 * JEI 结构兼容闸门。
 *
 * <p>本项目的四个 JEI 注入都写了 {@code require = 1}：JEI 一旦改名、改描述符或挪动字段，
 * Mixin 会直接注入失败，轻则整条功能静默消失，重则启动阶段抛错。这里在应用前用 JEI 自己的
 * 字节码核对目标结构，不匹配就只禁用对应注入并记下原因，让其余功能照常工作。</p>
 *
 * <p>只校验“注入点是否还存在”，不校验 JEI 版本号。版本号仅用于提示：同版本也可能被第三方
 * 改包，新版本也可能结构完全兼容。真正决定是否启用的是结构。</p>
 */
public final class JeiMixinPlugin implements IMixinConfigPlugin {

    private static final Logger LOGGER = LoggerFactory.getLogger("jei_commands/mixins");
    private static final String TESTED_JEI = "15.20.0.105";

    @Override
    public void onLoad(String mixinPackage) {
        String version = jeiVersion();
        if (version == null) {
            LOGGER.warn("[MixinGate] JEI 未加载；所有 JEI 注入将被禁用");
            return;
        }
        if (TESTED_JEI.equals(version)) {
            LOGGER.info("[MixinGate] JEI {}（已验证版本），开始结构核对", version);
        } else {
            LOGGER.warn("[MixinGate] JEI {} 与已验证版本 {} 不同；以结构核对结果为准",
                    version, TESTED_JEI);
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        String simpleName = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        Gate gate;
        try {
            gate = switch (simpleName) {
                case "RecipeManagerInternalMixin" -> recipeManagerGate();
                case "AnvilRecipeMakerMixin" -> anvilRecipeMakerGate();
                case "RecipeGuiLogicMixin" -> recipeGuiLogicGate();
                case "RecipeLayoutWithButtonsGhostButtonMixin" -> recipeLayoutWithButtonsGate();
                case "RecipeGuiLayoutsGhostMixin" -> recipeGuiLayoutsGate();
                default -> Gate.PASS;
            };
        } catch (Throwable t) {
            gate = Gate.fail("结构核对异常：" + t);
        }

        if (gate.ok()) {
            LOGGER.debug("[MixinGate] enabled {} ({})", simpleName, targetClassName);
            return true;
        }

        String feature = featureName(simpleName);
        MixinGateReport.disabled(feature, gate.reason());
        LOGGER.warn("[MixinGate] disabled {} ({}) — {}", feature, simpleName, gate.reason());
        return false;
    }

    private static Gate recipeManagerGate() {
        ClassNode node = node("mezz/jei/library/recipes/RecipeManagerInternal");
        if (node == null) return Gate.fail("RecipeManagerInternal 不存在");
        if (!hasMethod(node, "addRecipes",
                "(Lmezz/jei/api/recipe/RecipeType;Ljava/util/List;)V")) {
            return Gate.fail("addRecipes 签名变化");
        }
        return Gate.PASS;
    }

    /**
     * 铁砧附魔配方截断：目标方法是 private static 的两个重载，按描述符精确匹配三参那个。
     * 同时确认唯一入口 {@code getAnvilRecipes} 还在，否则即使注入了也没有调用方。
     */
    private static Gate anvilRecipeMakerGate() {
        ClassNode node = node("mezz/jei/library/plugins/vanilla/anvil/AnvilRecipeMaker");
        if (node == null) return Gate.fail("AnvilRecipeMaker 不存在");
        if (!hasMethod(node, "getBookEnchantmentRecipes",
                "(Lmezz/jei/api/recipe/vanilla/IVanillaRecipeFactory;"
                        + "Lmezz/jei/api/runtime/IIngredientManager;"
                        + "Lmezz/jei/api/ingredients/IIngredientHelper;)Ljava/util/stream/Stream;")) {
            return Gate.fail("getBookEnchantmentRecipes 三参重载签名变化");
        }
        if (!hasMethod(node, "getAnvilRecipes",
                "(Lmezz/jei/api/recipe/vanilla/IVanillaRecipeFactory;"
                        + "Lmezz/jei/api/runtime/IIngredientManager;)Ljava/util/List;")) {
            return Gate.fail("getAnvilRecipes 签名变化");
        }
        return Gate.PASS;
    }

    private static Gate recipeGuiLogicGate() {
        ClassNode node = node("mezz/jei/gui/recipes/RecipeGuiLogic");
        if (node == null) return Gate.fail("RecipeGuiLogic 不存在");
        if (!hasMethod(node, "showFocus", "(Lmezz/jei/api/recipe/IFocusGroup;)Z")) {
            return Gate.fail("showFocus 签名变化");
        }
        ClassNode lookup = node("mezz/jei/gui/recipes/lookups/IngredientLookupState");
        if (lookup == null) return Gate.fail("IngredientLookupState 不存在");
        String createDesc = "(Lmezz/jei/api/recipe/IRecipeManager;"
                + "Lmezz/jei/api/recipe/IFocusGroup;"
                + "Ljava/util/List;"
                + "Lmezz/jei/api/recipe/transfer/IRecipeTransferManager;"
                + ")Lmezz/jei/gui/recipes/lookups/ILookupState;";
        if (!hasMethod(lookup, "create", createDesc)) {
            return Gate.fail("IngredientLookupState.create 签名变化");
        }
        if (!hasCall(node, "showFocus", "(Lmezz/jei/api/recipe/IFocusGroup;)Z",
                "mezz/jei/gui/recipes/lookups/IngredientLookupState", "create", createDesc)) {
            return Gate.fail("showFocus 内不再调用 IngredientLookupState.create");
        }
        return Gate.PASS;
    }

    private static Gate recipeLayoutWithButtonsGate() {
        ClassNode node = node("mezz/jei/gui/recipes/RecipeLayoutWithButtons");
        if (node == null) return Gate.fail("RecipeLayoutWithButtons 不存在");
        if (!hasMethod(node, "createUserInputHandler",
                "()Lmezz/jei/gui/input/IUserInputHandler;")) {
            return Gate.fail("createUserInputHandler 签名变化");
        }
        if (!hasMethod(node, "recipeLayout",
                "()Lmezz/jei/api/gui/IRecipeLayoutDrawable;")) {
            return Gate.fail("recipeLayout 访问器签名变化");
        }
        return Gate.PASS;
    }

    private static Gate recipeGuiLayoutsGate() {
        ClassNode node = node("mezz/jei/gui/recipes/RecipeGuiLayouts");
        if (node == null) return Gate.fail("RecipeGuiLayouts 不存在");
        if (!hasField(node, "recipeLayoutsWithButtons", "Ljava/util/List;")) {
            return Gate.fail("recipeLayoutsWithButtons 字段变化");
        }
        if (!hasMethod(node, "draw",
                "(Lnet/minecraft/client/gui/GuiGraphics;II)Ljava/util/Optional;")) {
            return Gate.fail("draw 签名变化");
        }
        return Gate.PASS;
    }

    private static ClassNode node(String internalName) {
        try {
            return MixinService.getService()
                    .getBytecodeProvider()
                    .getClassNode(internalName.replace('/', '.'));
        } catch (Throwable t) {
            LOGGER.debug("[MixinGate] 读取 {} 失败：{}", internalName, t.toString());
            return null;
        }
    }

    private static boolean hasMethod(ClassNode node, String name, String desc) {
        for (var method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(desc)) return true;
        }
        return false;
    }

    /**
     * {@code @Redirect} 不只看目标方法是否存在，还要求它内部确实调用了被重定向的方法。
     * JEI 把调用挪去别的工厂时，方法签名可以完全不变，注入却会失败。
     */
    private static boolean hasCall(ClassNode owner, String methodName, String methodDesc,
                                   String targetOwner, String targetName, String targetDesc) {
        for (var method : owner.methods) {
            if (!method.name.equals(methodName) || !method.desc.equals(methodDesc)) continue;
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call
                        && call.owner.equals(targetOwner)
                        && call.name.equals(targetName)
                        && call.desc.equals(targetDesc)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasField(ClassNode node, String name, String desc) {
        for (var field : node.fields) {
            if (field.name.equals(name) && field.desc.equals(desc)) return true;
        }
        return false;
    }

    private static String featureName(String mixin) {
        return switch (mixin) {
            case "RecipeManagerInternalMixin" -> "奥术铁砧代理注册过滤";
            case "AnvilRecipeMakerMixin" -> "铁砧附魔配方生成截断";
            case "RecipeGuiLogicMixin" -> "R 键页签优先";
            case "RecipeLayoutWithButtonsGhostButtonMixin" -> "配方按钮输入链";
            case "RecipeGuiLayoutsGhostMixin" -> "配方状态标记";
            default -> mixin;
        };
    }

    private static String jeiVersion() {
        try {
            var modFile = FMLLoader.getLoadingModList().getModFileById("jei");
            if (modFile == null) return null;
            return modFile.getMods().stream()
                    .filter(mod -> "jei".equals(mod.getModId()))
                    .findFirst()
                    .map(mod -> mod.getVersion().toString())
                    .orElse(null);
        } catch (Throwable t) {
            LOGGER.debug("[MixinGate] 读取 JEI 版本失败：{}", t.toString());
            return null;
        }
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass,
                         String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass,
                          String mixinClassName, IMixinInfo mixinInfo) {
    }

    private record Gate(boolean ok, String reason) {
        private static final Gate PASS = new Gate(true, "");

        private static Gate fail(String reason) {
            return new Gate(false, reason);
        }
    }
}
