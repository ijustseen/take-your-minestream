package takeyourminestream.ijustseen.commands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.server.command.ServerCommandSource;
import takeyourminestream.ijustseen.filtering.BlockedUsernameManager;
import takeyourminestream.ijustseen.interfaces.IBanwordManager;
import takeyourminestream.ijustseen.interfaces.IChatConnectionManager;
import takeyourminestream.ijustseen.messages.MessageSpawner;
import takeyourminestream.ijustseen.platform.ClientHooks;
import takeyourminestream.ijustseen.utils.Logger;

import java.util.Set;

/**
 * Клиентские команды для NeoForge (RegisterClientCommandsEvent).
 */
public class CommandManager {
    private final IChatConnectionManager chatConnectionManager;
    private final IBanwordManager banwordManager;
    private final BlockedUsernameManager blockedUsernameManager;
    private final MessageSpawner messageSpawner;

    public CommandManager(
        IChatConnectionManager chatConnectionManager,
        IBanwordManager banwordManager,
        BlockedUsernameManager blockedUsernameManager,
        MessageSpawner messageSpawner
    ) {
        this.chatConnectionManager = chatConnectionManager;
        this.banwordManager = banwordManager;
        this.blockedUsernameManager = blockedUsernameManager;
        this.messageSpawner = messageSpawner;
    }

    public void registerCommands() {
        ClientHooks.get().registerClientCommands((dispatcher, registryAccess) -> {
            @SuppressWarnings("unchecked")
            CommandDispatcher<ServerCommandSource> typed = (CommandDispatcher<ServerCommandSource>) dispatcher;
            typed.register(buildRootCommand("streamchat"));
            typed.register(buildRootCommand("minestream"));
        });
    }

    private LiteralArgumentBuilder<ServerCommandSource> buildRootCommand(String name) {
        return literal(name)
            .then(literal("test")
                .then(argument("message", StringArgumentType.greedyString())
                    .executes(context -> executeTestCommand(StringArgumentType.getString(context, "message")))))
            .then(literal("stop")
                .executes(context -> executeStopCommand()))
            .then(literal("chat")
                .then(literal("start").executes(context -> executeChatStartCommand()))
                .then(literal("stop").executes(context -> executeChatStopCommand())))
            .then(literal("twitch")
                .then(literal("start").executes(context -> executeChatStartCommand()))
                .then(literal("stop").executes(context -> executeChatStopCommand())))
            .then(literal("banword")
                .then(literal("add")
                    .then(argument("word", StringArgumentType.word())
                        .executes(context -> executeBanwordAddCommand(StringArgumentType.getString(context, "word")))))
                .then(literal("remove")
                    .then(argument("word", StringArgumentType.word())
                        .executes(context -> executeBanwordRemoveCommand(StringArgumentType.getString(context, "word")))))
                .then(literal("list").executes(context -> executeBanwordListCommand())))
            .then(literal("blockuser")
                .then(literal("add")
                    .then(argument("username", StringArgumentType.word())
                        .executes(context -> executeBlockuserAddCommand(StringArgumentType.getString(context, "username")))))
                .then(literal("remove")
                    .then(argument("username", StringArgumentType.word())
                        .executes(context -> executeBlockuserRemoveCommand(StringArgumentType.getString(context, "username")))))
                .then(literal("list").executes(context -> executeBlockuserListCommand())))
            .then(literal("help").executes(context -> executeHelpCommand()));
    }

    private static LiteralArgumentBuilder<ServerCommandSource> literal(String name) {
        return net.minecraft.server.command.CommandManager.literal(name);
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<ServerCommandSource, ?> argument(
        String name,
        com.mojang.brigadier.arguments.ArgumentType<?> type
    ) {
        return net.minecraft.server.command.CommandManager.argument(name, type);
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
