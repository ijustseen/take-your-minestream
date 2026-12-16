package takeyourminestream.ijustseen.messages;

import takeyourminestream.ijustseen.integration.chat.ChatPlatform;

/**
 * Author & platform metadata attached to a displayed message (used for Twitch moderation actions).
 */
public record MessageAuthorMeta(
    ChatPlatform platform,
    String authorLogin,
    String authorDisplayName,
    String twitchUserId,
    String twitchRoomId
) {
    public String bestDisplayName() {
        if (authorDisplayName != null && !authorDisplayName.isBlank()) {
            return authorDisplayName;
        }
        return authorLogin != null ? authorLogin : "";
    }

    public boolean isTwitch() {
        return platform == ChatPlatform.TWITCH;
    }
}
