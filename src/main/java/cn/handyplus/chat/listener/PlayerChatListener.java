package cn.handyplus.chat.listener;

import cn.handyplus.chat.PlayerChat;
import cn.handyplus.chat.constants.ChatConstants;
import cn.handyplus.chat.core.ChannelUtil;
import cn.handyplus.chat.core.ChatUtil;
import cn.handyplus.chat.core.ShortcutUtil;
import cn.handyplus.chat.event.PlayerChannelChatEvent;
import cn.handyplus.chat.event.PlayerChannelTellEvent;
import cn.handyplus.chat.param.ChatParam;
import cn.handyplus.lib.annotation.HandyListener;
import cn.handyplus.lib.constants.BaseConstants;
import cn.handyplus.lib.core.CollUtil;
import cn.handyplus.lib.core.JsonUtil;
import cn.handyplus.lib.core.StrUtil;
import cn.handyplus.lib.util.BcUtil;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * 玩家聊天监听器
 *
 * @author handy
 */
@SuppressWarnings("deprecation")
@HandyListener
public class PlayerChatListener implements Listener {

    /**
     * 聊天信息处理
     *
     * @param event 事件
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChat(AsyncPlayerChatEvent event) {
        if (event.isCancelled()) {
            return;
        }
        Player player = event.getPlayer();
        // 取消事件
        this.cancelEvent(event);
        // 发送消息
        sendMsg(player, event.getMessage(), ChatUtil.getChannel(player), null);
    }

    /**
     * 取消事件
     * 关闭 cancelChatEvent 时不取消事件, 改为清空原版收件人, 使依赖 ignoreCancelled 的插件也能收到消息
     *
     * @param event 聊天事件
     */
    private void cancelEvent(AsyncPlayerChatEvent event) {
        boolean cancelChatEvent = BaseConstants.CONFIG.getBoolean("cancelChatEvent", true);
        if (cancelChatEvent) {
            event.setCancelled(true);
            return;
        }
        event.getRecipients().clear();
    }

    /**
     * 发送消息
     *
     * @param player         玩家
     * @param message        消息
     * @param channel        渠道
     * @param tellPlayerName 接收人
     * @return true 已进入消息发送流程
     * @since 1.1.5
     */
    public static boolean sendMsg(Player player, String message, String channel, String tellPlayerName) {
        // 构建消息参数
        ChatParam chatParam = ChatUtil.buildChatParam(player, channel);
        if (chatParam == null || CollUtil.isEmpty(chatParam.getChildList())) {
            return false;
        }
        // 净化玩家输入, 剥离 MiniMessage 标签
        message = ChatUtil.stripColor(player, message);
        // 聊天校验处理
        if (ChatUtil.chatCheck(player, message)) {
            return false;
        }
        // @处理
        List<String> mentionedPlayers = new ArrayList<>();
        message = ChatUtil.at(player, mentionedPlayers, message);
        // 参数构建
        BcUtil.BcMessageParam param = new BcUtil.BcMessageParam();
        param.setPluginName(PlayerChat.INSTANCE.getName());
        param.setPlayerName(player.getName());
        param.setTimestamp(System.currentTimeMillis());
        // 添加私信接收人 1.1.5
        chatParam.setTellPlayerName(tellPlayerName);
        // 添加附近的人 2.1.0
        chatParam.setNearbyPlayers(ChannelUtil.getNearbyPlayers(channel, player));
        // 添加世界隔离 3.10.0
        if (ChannelUtil.isWorldIsolate(channel)) {
            chatParam.setWorldKey(ChannelUtil.getWorldKey(player));
        }
        // 原消息内容
        chatParam.setMessage(message);
        // 快捷键节点替换
        ShortcutUtil.convert(player, channel, chatParam);
        // @玩家处理
        chatParam.setMentionedPlayers(mentionedPlayers);
        chatParam.setSource(param.getPluginName());
        param.setType(ChatConstants.CHAT_TYPE);
        param.setMessage(JsonUtil.toJson(chatParam));
        // 发送事件
        if (StrUtil.isEmpty(tellPlayerName)) {
            Bukkit.getServer().getPluginManager().callEvent(new PlayerChannelChatEvent(player, param));
        } else {
            Bukkit.getServer().getPluginManager().callEvent(new PlayerChannelTellEvent(player, param));
        }
        return true;
    }

}
