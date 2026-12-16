package takeyourminestream.ijustseen;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import takeyourminestream.ijustseen.platform.ClientHooks;
import takeyourminestream.ijustseen.platform.ModEnvironment;
import takeyourminestream.ijustseen.platform.NeoForgeClientHooks;
import takeyourminestream.ijustseen.ui.screen.ModConfigScreen;

@Mod(value = TakeYourMineStreamClient.FML_MOD_ID, dist = Dist.CLIENT)
public class NeoForgeEntrypoint {
    public NeoForgeEntrypoint(IEventBus modBus, ModContainer container) {
        if (FMLEnvironment.dist != Dist.CLIENT) {
            return;
        }
        ModEnvironment.bootstrap(FMLPaths.GAMEDIR.get(), FMLPaths.CONFIGDIR.get(), "neoforge");
        ClientHooks.install(new NeoForgeClientHooks(modBus));
        ModBootstrap.initClient(TakeYourMineStreamClient.createInstance());
        container.registerExtensionPoint(
            IConfigScreenFactory.class,
            (modContainer, parent) -> new ModConfigScreen(parent)
        );
    }
}
