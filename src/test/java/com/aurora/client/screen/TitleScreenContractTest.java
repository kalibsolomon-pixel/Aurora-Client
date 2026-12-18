package com.aurora.client.screen;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** The redesigned title screen (owner 2026-11-12, after OneClient's). */
class TitleScreenContractTest {
    private static final String SCREEN = SourceTree.read("screen/AuroraTitleScreen.java");

    @Test void oneSharedScreenWithTheReferenceButtonsInOrder() {
        for (String v : new String[]{"26.1", "26.2", "26.3"}) {
            assertFalse(Files.exists(Path.of("adapters/minecraft-" + v + "/src/client/java/com/aurora/client/screen/AuroraTitleScreen.java")),
                    v + " no longer carries its own copy");
        }
        String[] order = {
                "addCard(0, Component.translatable(\"aurora.button.singleplayer\"), \"person\"",
                "addCard(1, Component.translatable(\"aurora.button.multiplayer\"), \"group\"",
                "addCard(2, Component.translatable(\"menu.online\"), \"language\"",
                "addCard(3, Component.translatable(\"aurora.button.settings\"), \"settings\"",
                "addCard(4, Component.translatable(\"aurora.button.mods\"), \"extension\""};
        int at = -1;
        for (String card : order) {
            int next = SCREEN.indexOf(card);
            assertTrue(next > at, card);
            at = next;
        }
        assertTrue(SCREEN.contains("new SelectWorldScreen(this)"));
        assertTrue(SCREEN.contains("new JoinMultiplayerScreen(this)"));
        assertTrue(SCREEN.contains("new RealmsMainScreen(this)"));
        assertTrue(SCREEN.contains("NativeUi.optionsScreen(this.minecraft, this)"));
        assertTrue(SCREEN.contains("new CreditsAndAttributionScreen(this)"), "the copyright line opens the credits, as vanilla's");
    }

    @Test void modsOpensModMenuAndIsAbsentWithoutIt() {
        assertTrue(SCREEN.contains("AuroraModMenuApi.open(this)"));
        // Without Mod Menu there is no Mods card; Settings spans the pair (2026-11-14).
        assertTrue(SCREEN.contains("if (AuroraModMenuApi.available()) {\n            addCard(4,"));
        assertTrue(SCREEN.contains("settings.setWidth(pair.x() + pair.width() - settings.getX());"));
        assertFalse(SCREEN.contains("openOrFallback"), "Mods never falls back to Aurora; Aurora has its own button");
    }

    @Test void topBarIsAuroraFullscreenQuit() {
        // Memory's library joins between Aurora and Fullscreen while Memory is on (2026-12-10).
        int aurora = SCREEN.indexOf("composition.icon(0)");
        int memory = SCREEN.indexOf("new com.aurora.client.memory.MemoryLibraryScreen(this)");
        int fullscreen = SCREEN.indexOf("var fullscreen = composition.icon(slot++)");
        int quit = SCREEN.indexOf("var quit = composition.icon(slot)");
        assertTrue(aurora >= 0 && aurora < memory && memory < fullscreen && fullscreen < quit);
        assertTrue(SCREEN.contains("memory ? 4 : 3"), "the library icon only shows while Memory is on");
        assertTrue(SCREEN.contains("IconButton.brand("));
        assertTrue(SCREEN.contains("option.set(!option.get());"), "fullscreen goes through the video option, as the settings do");
        assertTrue(SCREEN.contains("() -> this.minecraft.stop()"));
    }

    @Test void accountCardOnlyShowsTheSignedInAccountAndNeverTheNetwork() {
        assertTrue(SCREEN.contains("this.minecraft.getSkinManager().createLookup(com.aurora.client.util.ProfileWait.gameProfile(this.minecraft,"),
                "the skin comes through Minecraft's own lookup");
        // ADR 0009: the profile is the fetched one or the signed-in session's, never another account's.
        String wait = com.aurora.client.SourceTree.read("util/ProfileWait.java");
        assertTrue(wait.contains("return mc.getGameProfile();"));
        assertTrue(wait.contains("return new GameProfile(mc.getUser().getProfileId(), mc.getUser().getName());"));
        for (String banned : new String[]{"ServerStatusPinger", "ServerList", "HttpClient", "URLConnection", "getAccessToken", "Session"}) {
            assertFalse(SCREEN.contains(banned), banned);
        }
        assertTrue(SCREEN.contains("aurora.title.account_switcher_missing"));
    }

    @Test void accountDialogsLeavePasswordsToTheSwitchersOwnFormatter() {
        assertTrue(SourceTree.read("mixin/TextEditingMixin.java").contains("!com.aurora.client.screen.AuroraAccountSwitcherApi.isPopupField(self)"),
                "Never capture masked fields in the undo history");
        if (SourceTree.ADAPTER.endsWith("26.4")) return;
        assertTrue(SourceTree.read("mixin/EditBoxMixin.java").contains("!com.aurora.client.screen.AuroraAccountSwitcherApi.isPopupField(this)"),
                "The generic field renderer draws raw text");
        String field = SourceTree.read("mixin/IasFieldMixin.java");
        assertFalse(field.contains("getValue("));
        for (String source : new String[]{"screen/IasTheme", "mixin/IasScreenMixin", "mixin/IasEntryMixin", "mixin/IasFieldMixin", "mixin/IasSkinMixin"}) {
            String text = SourceTree.read(source + ".java");
            for (String banned : new String[]{"import ru.vidtu", "IASStorage", "LoginData", "MSAuth", "getAccessToken"}) {
                assertFalse(text.contains(banned), source + " must remain independent of " + banned);
            }
        }
    }

    @Test void accountCardIsInGameAccountSwitchersEntryPoint() {
        // Owner 2026-11-12: IAS-style switching, with IAS itself unchanged.
        String api = SourceTree.read("screen/AuroraAccountSwitcherApi.java");
        assertTrue(api.contains("isModLoaded(\"ias\")"));
        assertTrue(api.contains("\"ru.vidtu.ias.screen.AccountScreen\""));
        assertTrue(api.contains("getConstructor(Screen.class).newInstance(parent)"));
        assertFalse(api.contains("import ru.vidtu"), "no compile-time dependency on IAS");
        assertTrue(SCREEN.contains("Screen accounts = switcher ? AuroraAccountSwitcherApi.open(AuroraTitleScreen.this) : null;"));
        assertTrue(SCREEN.contains("else showAccount(!accountOpen);"), "without IAS the card keeps its read-only dropdown");
        for (String banned : new String[]{"IASStorage", "LoginData", "MSAuth", "getAccessToken"}) {
            assertFalse(SCREEN.contains(banned) || api.contains(banned), banned + ": IAS keeps its accounts to itself");
        }
    }

    @Test void wordmarkHasItsOwnFontAndIsNeverReCased() throws Exception {
        assertTrue(SCREEN.contains("Identifier.fromNamespaceAndPath(\"aurora\", \"wordmark\")"));
        assertTrue(SCREEN.contains("Identifier.fromNamespaceAndPath(\"aurora\", \"wordmark_sdf\")"));
        assertTrue(SCREEN.contains("? WORDMARK_SDF : WORDMARK"), "SDF changes only how the wordmark rasterizes");
        assertTrue(SCREEN.contains("Component.literal(WORDMARK_TEXT.substring(i, i + 1)).withStyle(wordmarkStyle).getVisualOrderText()"),
                "the wordmark keeps its own case, tracking and font");
        assertTrue(Files.readString(Path.of("adapters/shared/src/client/resources/assets/aurora/font/wordmark.json"))
                .contains("\"file\": \"aurora:poppins-bold.ttf\""));
    }

    @Test void resourcePackPanoramaIsOptionalAndMotionAware() {
        assertEquals(com.aurora.client.config.TitleBackdrop.ROTATION,
                com.aurora.client.config.AuroraConfig.defaults().customTitleBackdrop);
        String browser = SourceTree.read("screen/BrowserTheme.java");
        assertTrue(SCREEN.contains("BrowserTheme.drawPanorama(ctx, this)"));
        assertTrue(browser.contains("cfg.customTitleBackdrop == TitleBackdrop.GRADIENT"));
        assertTrue(browser.contains("!AuroraConfig.get().reducedMotion && minecraft.options.screenEffectScale().get() > 0.0"));
        assertTrue(browser.contains("NativeUi.titlePanorama(minecraft, ctx, screen.width, screen.height, shouldSpin(minecraft))"));
        assertFalse(browser.contains("new Panorama("));
        String nativeUi = SourceTree.read("adapter/NativeUi.java");
        assertTrue(nativeUi.contains("gameRenderer.getPanorama().extractRenderState")
                || nativeUi.contains("renderer.panorama().extractRenderState"));
        assertFalse(SCREEN.contains("composition.stack()"), "buttons float individually over the panorama");
    }

    @Test void browserFormsShareTheListBackdropAndKeepTheirPanels() {
        String browser = SourceTree.read("screen/BrowserTheme.java");
        assertTrue(browser.contains("return screen instanceof ManageServerScreen || screen instanceof DirectJoinServerScreen;"));
        String background = browser.substring(browser.indexOf("public static void background("),
                browser.indexOf("public static boolean drawWorldTab("));
        assertTrue(background.contains("if (!drawPanorama(g, screen)) drawAtmosphere(g, screen);"),
                "all themed browser screens should try the selected backdrop before the gradient");
        assertFalse(background.contains("listScreen(screen)"), "Add Server and Direct Connection are not lists");
        assertTrue(background.indexOf("MaterialSurface.cached(") > background.indexOf("drawPanorama("));
        assertFalse(background.contains("return;"), "a drawn panorama must not skip the form panel and divider");
    }

    @Test void joiningAndLoadingCanStartOrKeepASceneWithoutAdvancingTheTitle() {
        String browser = SourceTree.read("screen/BrowserTheme.java");
        String gate = browser.substring(browser.indexOf("private static boolean canShowPanorama("),
                browser.indexOf("private static boolean useAuroraScene("));
        assertTrue(gate.contains("screen != null && (Minecraft.getInstance().level == null"));
        for (String screen : new String[]{"ConnectScreen", "DisconnectedScreen", "LevelLoadingScreen", "GenericMessageScreen"}) {
            assertTrue(gate.contains("screen instanceof " + screen), screen);
        }
        String request = browser.substring(browser.indexOf("public static boolean menuPanorama("),
                browser.indexOf("static boolean drawPanorama("));
        assertTrue(request.contains("!canShowPanorama(screen)"), "drawing follows the same level gate as retirement");
        assertTrue(request.contains("if (!sceneReady(minecraft))"), "a direct join can prepare the first texture");
        assertTrue(browser.contains("new TitleScenes(minecraft.getTextureManager(), SESSION_SCENE)"));
        assertTrue(browser.contains("static final String SESSION_SCENE"));
        assertFalse(SCREEN.contains("BrowserTheme.leaveTitle()"));
        assertFalse(browser.contains("advanceOnReturn"));
    }

    @Test void nestedSettingsShareTheMenuPanoramaWithoutBrowserStyling() {
        String browser = SourceTree.read("screen/BrowserTheme.java");
        String hook = SourceTree.read("mixin/BrowserBackgroundMixin.java");
        assertTrue(hook.contains("method = \"extractPanorama\""),
                "vanilla options and Aurora's glass screens both request Screen.extractPanorama");
        assertTrue(hook.contains("BrowserTheme.menuPanorama("));
        assertTrue(browser.contains("flatLabels = applies(screen)"), "browser styling stays opt-in");
        assertTrue(browser.contains("scenes != null && !useAuroraScene(screen)"));
        assertTrue(browser.contains("if (scenes == null || !useAuroraScene(screen)) return fallback;"),
                "texture lookup and retirement must agree throughout nested menus");
        String gate = browser.substring(browser.indexOf("private static boolean useAuroraScene("),
                browser.indexOf("public static Identifier panoramaTexture("));
        assertFalse(gate.contains("instanceof"), "nested menus need no screen allowlist");
        assertTrue(gate.contains("canShowPanorama(screen)"));
        assertTrue(gate.contains("cfg.customTitleScreen && cfg.customTitleBackdrop == TitleBackdrop.ROTATION"));
    }

    @Test void atmosphereAllocatesOnceAndHonoursReducedMotion() {
        String atmosphere = SourceTree.read("ui/util/MenuAtmosphere.java");
        int draw = atmosphere.indexOf("public void draw(");
        int end = atmosphere.indexOf("public void dispose()");
        String body = atmosphere.substring(draw, end);
        assertFalse(body.contains("new "), "a frame allocates nothing");
        assertTrue(atmosphere.contains("screenEffectScale().get() <= 0.0"));
        assertTrue(atmosphere.contains("if (reducedMotion()) dt = 0;"));
        assertTrue(SCREEN.contains("atmosphere.draw(ctx, this.width, this.height);"));
        assertTrue(SCREEN.contains("atmosphere.dispose();"), "its textures go when the screen does");
        assertFalse(SCREEN.contains("GlassSurface.renderMenuPanorama"), "the title does not need a glass capture");
        // Profiled 2026-11-12: the account name was re-fitted every frame.
        String fit = "AuroraFontRenderer.ellipsize(font, value";
        assertTrue(SCREEN.contains(fit) && SCREEN.indexOf(fit) == SCREEN.lastIndexOf(fit),
                "the account names are fitted through FittedText only");
        assertTrue(SCREEN.contains("cardName.fit(font, getMessage().getString()"));
    }
}
