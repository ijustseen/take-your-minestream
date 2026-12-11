package takeyourminestream.ijustseen.commands;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import takeyourminestream.ijustseen.filtering.BlockedUsernameManager;
import takeyourminestream.ijustseen.interfaces.IBanwordManager;
import takeyourminestream.ijustseen.interfaces.IChatConnectionManager;
import takeyourminestream.ijustseen.messages.MessageSpawner;
import takeyourminestream.ijustseen.platform.ClientHooks;
import takeyourminestream.ijustseen.utils.Logger;

import java.util.Set;

/**
 * Менеджер команд мода
 */
public class CommandManager {
    private final IChatConnectionManager chatConnectionManager;
    private final IBanwordManager banwordManager;
    private final BlockedUsernameManager blockedUsernameManager;
    private final MessageSpawner messageSpawner;

    public CommandManager(IChatConnectionManager chatConnectionManager, IBanwordManager banwordManager, BlockedUsernameManager blockedUsernameManager, MessageSpawner messageSpawner) {
        this.chatConnectionManager = chatConnectionManager;
        this.banwordManager = banwordManager;
        this.blockedUsernameManager = blockedUsernameManager;
        this.messageSpawner = messageSpawner;
    }

    public void registerCommands() {
        ClientHooks.get().registerClientCommands((dispatcher, registryAccess) -> {
            @SuppressWarnings("unchecked")
            var typed = (com.mojang.brigadier.CommandDispatcher<FabricClientCommandSource>) dispatcher;
            typed.register(buildRootCommand("streamchat"));
            typed.register(buildRootCommand("minestream"));
        });
    }

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<FabricClientCommandSource> buildRootCommand(String name) {
        return ClientCommandManager.literal(name)
                .then(ClientCommandManager.literal("test")
                    .then(ClientCommandManager.argument("message", StringArgumentType.greedyString())
                        .executes(context -> {
                            String message = StringArgumentType.getString(context, "message");
                            return executeTestCommand(message);
                        })))
                .then(ClientCommandManager.literal("stop")
                    .executes(context -> executeStopCommand()))
                .then(ClientCommandManager.literal("chat")
                    .then(ClientCommandManager.literal("start")
                        .executes(context -> executeChatStartCommand()))
                    .then(ClientCommandManager.literal("stop")
                        .executes(context -> executeChatStopCommand())))
                .then(ClientCommandManager.literal("twitch")
                    .then(ClientCommandManager.literal("start")
                        .executes(context -> executeChatStartCommand()))
                    .then(ClientCommandManager.literal("stop")
                        .executes(context -> executeChatStopCommand())))
                .then(ClientCommandManager.literal("banword")
                    .then(ClientCommandManager.literal("add")
                        .then(ClientCommandManager.argument("word", StringArgumentType.word())
                            .executes(context -> {
                                String word = StringArgumentType.getString(context, "word");
                                return executeBanwordAddCommand(word);
                            })))
                    .then(ClientCommandManager.literal("remove")
                        .then(ClientCommandManager.argument("word", StringArgumentType.word())
                            .executes(context -> {
                                String word = StringArgumentType.getString(context, "word");
                                return executeBanwordRemoveCommand(word);
                            })))
                    .then(ClientCommandManager.literal("list")
                        .executes(context -> executeBanwordListCommand())))
                .then(ClientCommandManager.literal("blockuser")
                    .then(ClientCommandManager.literal("add")
                        .then(ClientCommandManager.argument("username", StringArgumentType.word())
                            .executes(context -> {
                                String username = StringArgumentType.getString(context, "username");
                                return executeBlockuserAddCommand(username);
                            })))
                    .then(ClientCommandManager.literal("remove")
                        .then(ClientCommandManager.argument("username", StringArgumentType.word())
                            .executes(context -> {
                                String username = StringArgumentType.getString(context, "username");
                                return executeBlockuserRemoveCommand(username);
                            })))
                    .then(ClientCommandManager.literal("list")
                        .executes(context -> executeBlockuserListCommand())))
                .then(ClientCommandManager.literal("help")
                    .executes(context -> executeHelpCommand()));
    }

    private int executeTestCommand(String message) {
        messageSpawner.setCurrentMessage(message);
        Logger.sendInfoToPlayer("Test message set: " + message);
        return 1;
    }

    private int executeStopCommand() {
        messageSpawner.setCurrentMessage("");
        chatConnectionManager.disconnect();
        Logger.sendInfoToPlayer("Mod stopped");
        return 1;
    }

    private int executeChatStartCommand() {
        chatConnectionManager.connect(messageSpawner);
        return 1;
    }

    private int executeChatStopCommand() {
        chatConnectionManager.disconnect();
        return 1;
    }

    private int executeBanwordAddCommand(String word) {
        banwordManager.addBanword(word);
        Logger.sendInfoToPlayer("Banword added: " + word);
        return 1;
    }

    private int executeBanwordRemoveCommand(String word) {
        banwordManager.removeBanword(word);
        Logger.sendInfoToPlayer("Banword removed: " + word);
        return 1;
    }

    private int executeBanwordListCommand() {
        Set<String> banwords = banwordManager.getBanwords();
        if (banwords.isEmpty()) {
            Logger.sendInfoToPlayer("Banword list is empty");
        } else {
            Logger.sendInfoToPlayer("Banword list (" + banwords.size() + "):");
            for (String banword : banwords) {
                Logger.sendToPlayer("  - " + banword);
            }
        }
        return 1;
    }

    private int executeBlockuserAddCommand(String username) {
        blockedUsernameManager.addBlockedUsername(username);
        Logger.sendInfoToPlayer("Username added to blocklist: " + username);
        return 1;
    }

    private int executeBlockuserRemoveCommand(String username) {
        blockedUsernameManager.removeBlockedUsername(username);
        Logger.sendInfoToPlayer("Username removed from blocklist: " + username);
        return 1;
    }

    private int executeBlockuserListCommand() {
        Set<String> blocked = blockedUsernameManager.getBlockedUsernames();
        if (blocked.isEmpty()) {
            Logger.sendInfoToPlayer("Username blocklist is empty");
        } else {
            Logger.sendInfoToPlayer("Username blocklist (" + blocked.size() + "):");
            for (String username : blocked) {
                Logger.sendToPlayer("  - " + username);
            }
        }
        return 1;
    }

    private int executeHelpCommand() {
        Logger.sendInfoToPlayer("=== Take Your Stream Chat — Commands ===");
        Logger.sendInfoToPlayer("/streamchat test <message> — display a test message");
        Logger.sendInfoToPlayer("/streamchat stop — clear messages and disconnect chats");
        Logger.sendInfoToPlayer("/streamchat chat start — connect to all enabled platforms");
        Logger.sendInfoToPlayer("/streamchat chat stop — disconnect from chats");
        Logger.sendInfoToPlayer("/streamchat banword add|remove|list — manage banwords");
        Logger.sendInfoToPlayer("/streamchat blockuser add|remove|list — manage username blocklist");
        Logger.sendInfoToPlayer("/streamchat help — show this help");
        Logger.sendInfoToPlayer("Alias: /minestream … (same commands)");
        return 1;
    }
}
