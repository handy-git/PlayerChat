package cn.handyplus.chat.core;

import cn.handyplus.chat.constants.ChatConstants;
import cn.handyplus.chat.hook.PlaceholderApiUtil;
import cn.handyplus.chat.param.ChatChildParam;
import cn.handyplus.chat.param.ChatParam;
import cn.handyplus.chat.util.ConfigUtil;
import cn.handyplus.chat.util.PapiConditionUtil;
import cn.handyplus.lib.constants.BaseConstants;
import cn.handyplus.lib.core.CollUtil;
import cn.handyplus.lib.core.JsonUtil;
import cn.handyplus.lib.core.Pair;
import cn.handyplus.lib.core.PatternUtil;
import cn.handyplus.lib.core.StrUtil;
import cn.handyplus.lib.internal.HandySchedulerUtil;
import cn.handyplus.lib.internal.PlayerSchedulerUtil;
import cn.handyplus.lib.util.BaseUtil;
import cn.handyplus.lib.util.BcUtil;
import cn.handyplus.lib.util.HandyConfigUtil;
import cn.handyplus.lib.util.HandyPermissionUtil;
import cn.handyplus.lib.util.ItemStackUtil;
import cn.handyplus.lib.util.MessageUtil;
import cn.handyplus.lib.util.RgbTextUtil;
import cn.handyplus.lib.util.XSeriesUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 聊天解析工具
 *
 * @author handy
 */
public class ChatUtil {

    /**
     * 异步发送消息
     *
     * @param msg          消息内容
     * @param isConsoleMsg 打印消息
     */
    public static void asyncSendMsg(BcUtil.BcMessageParam msg, boolean isConsoleMsg) {
        HandySchedulerUtil.runTaskAsynchronously(() -> sendTextMsg(msg, isConsoleMsg));
    }

    /**
     * 发送消息
     *
     * @param param        消息内容
     * @param isConsoleMsg 打印消息
     */
    public synchronized static void sendTextMsg(BcUtil.BcMessageParam param, boolean isConsoleMsg) {
        String chatParamJson = param.getMessage();
        ChatParam chatParam = JsonUtil.toBean(chatParamJson, ChatParam.class);
        String channel = chatParam.getChannel();
        // 频道是否开启
        String channelEnable = ChannelUtil.isChannelEnable(channel);
        if (StrUtil.isEmpty(channelEnable)) {
            return;
        }
        RgbTextUtil rgbTextUtil = buildMsg(chatParam, param.getType());
        // 获取配置
        boolean atEnable = ChatConstants.CHAT_TYPE.equals(param.getType()) && ConfigUtil.CHAT_CONFIG.getBoolean("at.enable");
        String atSound = atEnable ? ConfigUtil.CHAT_CONFIG.getString("at.sound") : null;
        String channelSound = ConfigUtil.CHAT_CONFIG.getString("chat." + channelEnable + ".sound");
        Pair<Boolean, List<UUID>> nearbyPlayersPair = chatParam.getNearbyPlayers();
        boolean nearbyEnable = nearbyPlayersPair != null && Boolean.TRUE.equals(nearbyPlayersPair.getKey());
        Set<UUID> nearbyPlayerSet = nearbyEnable ? new HashSet<>(nearbyPlayersPair.getValue()) : Collections.emptySet();
        // 世界隔离键, 为空时不启用
        String worldKey = chatParam.getWorldKey();
        // 是否需要世界隔离: 本服开启隔离, 或发送端已标记世界隔离
        boolean needWorldIsolate = ChannelUtil.isWorldIsolate(channel) || StrUtil.isNotEmpty(worldKey);
        // 根据频道发送消息
        for (Player onlinePlayer : ChannelUtil.getChannelPlayer(channel)) {
            // 判断是否开启私信
            boolean tellPlayer = StrUtil.isNotEmpty(chatParam.getTellPlayerName());
            if (tellPlayer && !onlinePlayer.getName().equals(chatParam.getTellPlayerName())) {
                continue;
            }
            // 判断是否开启世界隔离, 私信不受世界隔离限制
            if (!tellPlayer && needWorldIsolate && !ChannelUtil.getWorldKey(onlinePlayer).equals(worldKey)) {
                continue;
            }
            // 判断是否开启附近的人
            if (nearbyEnable && !nearbyPlayerSet.contains(onlinePlayer.getUniqueId())) {
                continue;
            }
            // 判断是否开启屏蔽
            List<String> ignoreList = ChatConstants.PLAYER_IGNORE_MAP.get(onlinePlayer.getUniqueId());
            List<String> whiteList = ChatConstants.PLAYER_IGNORE_WHITE_MAP.get(onlinePlayer.getUniqueId());
            if (isIgnorePlayer(ignoreList, whiteList, param.getPlayerName(), onlinePlayer.getName())) {
                continue;
            }
            rgbTextUtil.send(onlinePlayer);
            // 如果开启艾特，发送消息
            if (atEnable && CollUtil.isNotEmpty(chatParam.getMentionedPlayers()) && CollUtil.contains(chatParam.getMentionedPlayers(), onlinePlayer.getName())) {
                playSound(onlinePlayer, atSound);
            }
            // 播放频道发言音效
            playSound(onlinePlayer, channelSound);
        }
        // 控制台消息
        if (isConsoleMsg) {
            Player sendPlayer = Bukkit.getPlayerExact(param.getPlayerName());
            String consoleFormat = BaseConstants.CONFIG.getString("consoleFormat", "${channel} ${player}: ${message}");
            if (sendPlayer != null) {
                consoleFormat = replaceStr(sendPlayer, ChannelUtil.getChannelName(channel), consoleFormat);
            }
            consoleFormat = StrUtil.replace(consoleFormat, "message", BaseUtil.stripColor(chatParam.getMessage()));
            MessageUtil.sendConsoleMessage(consoleFormat);
        }
    }

    /**
     * 判断接收者是否屏蔽发送者消息
     *
     * @param ignoreList     接收者屏蔽列表
     * @param whiteList      接收者屏蔽白名单
     * @param sendPlayerName 发送者名称
     * @param receiveName    接收者名称
     * @return true 已屏蔽
     */
    private static boolean isIgnorePlayer(List<String> ignoreList, List<String> whiteList, String sendPlayerName, String receiveName) {
        if (CollUtil.isEmpty(ignoreList)) {
            return false;
        }
        if (!CollUtil.contains(ignoreList, ChatConstants.ALL)) {
            return CollUtil.contains(ignoreList, sendPlayerName);
        }
        if (receiveName.equals(sendPlayerName)) {
            return false;
        }
        return CollUtil.isEmpty(whiteList) || !CollUtil.contains(whiteList, sendPlayerName);
    }

    /**
     * 构建消息
     *
     * @param player  玩家
     * @param channel 频道
     * @return 参数
     */
    public static @Nullable ChatParam buildChatParam(@NotNull Player player, @NotNull String channel) {
        // 频道是否开启
        String channelEnable = ChannelUtil.isChannelEnable(channel);
        if (StrUtil.isEmpty(channelEnable)) {
            return null;
        }
        String channelName = ChannelUtil.getChannelName(channel);
        Set<String> keySet = HandyConfigUtil.getKey(ConfigUtil.CHAT_CONFIG, "chat." + channelEnable + ".format");
        List<ChatChildParam> childList = new ArrayList<>();

        // 已匹配的组（同一组内只显示第一个满足条件的节点）
        Set<String> matchedGroups = new HashSet<>();

        for (String key : keySet) {
            // 节点权限
            String permission = ConfigUtil.CHAT_CONFIG.getString("chat." + channelEnable + ".format." + key + ".permission");
            if (StrUtil.isNotEmpty(permission) && !player.hasPermission(permission)) {
                continue;
            }
            // 节点变量条件
            List<String> conditionList = ConfigUtil.CHAT_CONFIG.getStringList("chat." + channelEnable + ".format." + key + ".condition");
            if (!PapiConditionUtil.checkCondition(player, channelName, conditionList)) {
                continue;
            }

            String text = ConfigUtil.CHAT_CONFIG.getString("chat." + channelEnable + ".format." + key + ".text");
            List<String> hover = ConfigUtil.CHAT_CONFIG.getStringList("chat." + channelEnable + ".format." + key + ".hover");
            String click = ConfigUtil.CHAT_CONFIG.getString("chat." + channelEnable + ".format." + key + ".click");
            String clickSuggest = ConfigUtil.CHAT_CONFIG.getString("chat." + channelEnable + ".format." + key + ".clickSuggest");
            String group = ConfigUtil.CHAT_CONFIG.getString("chat." + channelEnable + ".format." + key + ".group");

            // 处理分组：同组内只显示第一个满足条件的
            if (StrUtil.isNotEmpty(group) && !matchedGroups.add(group)) {
                continue;
            }

            // 替换变量
            text = replaceStr(player, channelName, text);
            hover = replaceStr(player, channelName, hover);
            click = replaceStr(player, channelName, click);
            clickSuggest = replaceStr(player, channelName, clickSuggest);
            ChatChildParam chatChildParam = ChatChildParam.builder().text(text).hover(hover).click(click).clickSuggest(clickSuggest).build();
            childList.add(chatChildParam);
        }
        // 构建参数
        return ChatParam.builder().channel(channel).childList(childList).build();
    }

    /**
     * 构建消息
     *
     * @param chatParam 入参
     * @param type      类型
     */
    public static @NotNull RgbTextUtil buildMsg(@NotNull ChatParam chatParam, @NotNull String type) {
        // 加载玩家消息的颜色
        for (ChatChildParam chatChildParam : chatParam.getChildList()) {
            chatChildParam.setText(StrUtil.replace(chatChildParam.getText(), "message", chatParam.getMessage()));
        }
        // 构建消息
        List<RgbTextUtil> rgbTextUtilList = new ArrayList<>();
        for (ChatChildParam chatChildParam : chatParam.getChildList()) {
            RgbTextUtil textComponent = RgbTextUtil.init(chatChildParam.getText());
            if (ChatConstants.ITEM_TYPE.equals(type) && StrUtil.isNotEmpty(chatChildParam.getHoverItem())) {
                ItemStack hoverItem = ItemStackUtil.itemStackDeserialize(chatChildParam.getHoverItem());
                // 无效物品不构建 hover 事件
                if (!Material.AIR.equals(hoverItem.getType())) {
                    textComponent.addHoverText(hoverItem);
                }
            } else {
                textComponent.addHoverText(CollUtil.listToStr(chatChildParam.getHover(), "\n"));
            }
            textComponent.addClickSuggestCommand(chatChildParam.getClickSuggest());
            textComponent.addClickCommand(chatChildParam.getClick());
            textComponent.addClickUrl(chatChildParam.getUrl());
            rgbTextUtilList.add(textComponent);
        }
        // 构建消息
        RgbTextUtil first = RgbTextUtil.init("");
        for (RgbTextUtil rgbTextUtil : rgbTextUtilList) {
            first.addExtra(rgbTextUtil);
        }
        return first;
    }

    /**
     * 解析内部变量
     *
     * @param player      玩家
     * @param channelName 频道名称
     * @param str         内容
     * @return 新内容
     */
    public static String replaceStr(Player player, String channelName, String str) {
        if (StrUtil.isEmpty(str)) {
            return str;
        }
        str = StrUtil.replace(str, "channel", channelName);
        str = StrUtil.replace(str, "player", player.getName());
        str = StrUtil.replace(str, "nickName", ChatConstants.PLAYER_CHAT_NICK.getOrDefault(player.getUniqueId(), player.getName()));
        str = StrUtil.replace(str, "serverName", BaseConstants.CONFIG.getString("serverName"));
        str = replaceColorStr(player, str);
        // head组件解析
        str = BaseUtil.headComponent(str, player.getName());
        // 解析 papi 变量
        str = PlaceholderApiUtil.set(player, str);
        return str;
    }

    /**
     * 解析内部变量
     *
     * @param player      玩家
     * @param channelName 频道名称
     * @param strList     内容集合
     * @return 新内容
     */
    public static List<String> replaceStr(Player player, String channelName, List<String> strList) {
        if (CollUtil.isEmpty(strList)) {
            return strList;
        }
        List<String> newStrList = new ArrayList<>();
        for (String str : strList) {
            newStrList.add(replaceStr(player, channelName, str));
        }
        return newStrList;
    }

    /**
     * 解析玩家颜色变量
     *
     * @param player 玩家
     * @param str    内容
     * @return 新内容
     */
    public static String replaceColorStr(Player player, String str) {
        Matcher matcher = ChatConstants.COLOR_VARIABLE_PATTERN.matcher(str);
        StringBuffer stringBuffer = new StringBuffer();
        Map<String, String> colorMap = ChatConstants.PLAYER_COLOR_CACHE.getOrDefault(player.getUniqueId(), Collections.emptyMap());
        while (matcher.find()) {
            String color = colorMap.getOrDefault(matcher.group(1), "");
            matcher.appendReplacement(stringBuffer, Matcher.quoteReplacement(color));
        }
        matcher.appendTail(stringBuffer);
        return stringBuffer.toString();
    }

    /**
     * 处理@人
     *
     * @param player           玩家
     * @param mentionedPlayers 被@的人
     * @param message          消息
     * @return 新消息
     * @since 1.0.9
     */
    public static String at(@NotNull Player player, List<String> mentionedPlayers, String message) {
        boolean enable = ConfigUtil.CHAT_CONFIG.getBoolean("at.enable");
        if (!enable) {
            return message;
        }
        List<String> messageList = StrUtil.strToStrList(message, " ");
        boolean autoAt = ConfigUtil.CHAT_CONFIG.getBoolean("at.autoAt", true);
        if (autoAt) {
            for (String name : messageList) {
                if (CollUtil.contains(ChatConstants.PLAYER_LIST, name)) {
                    String namePattern = "(?<!\\S)" + Pattern.quote(name) + "(?!\\S)";
                    message = message.replaceFirst(namePattern, Matcher.quoteReplacement("@" + name));
                }
            }
        }
        // 提取@的玩家名
        mentionedPlayers.addAll(PatternUtil.extractAtTags(message));
        if (CollUtil.isEmpty(mentionedPlayers)) {
            return message;
        }
        // 将 @玩家名 替换为高亮显示
        boolean keepAt = ConfigUtil.CHAT_CONFIG.getBoolean("at.keepAt", false);
        String atColor = ConfigUtil.CHAT_CONFIG.getString("at.atColor", "&9");
        String afterColor = ConfigUtil.CHAT_CONFIG.getString("at.afterColor", "&r");
        afterColor = replaceColorStr(player, afterColor);
        for (String playerName : mentionedPlayers) {
            String mentionPattern = "(?<!\\S)" + Pattern.quote("@" + playerName) + "(?!\\S)";
            String replacement = atColor + (keepAt ? "@" : "") + playerName + afterColor;
            message = message.replaceAll(mentionPattern, Matcher.quoteReplacement(replacement));
        }
        return message;
    }

    /**
     * 播放声音
     *
     * @param player   玩家
     * @param soundStr 声音
     * @since 1.0.9
     */
    private static void playSound(Player player, String soundStr) {
        if (StrUtil.isEmpty(soundStr)) {
            return;
        }
        Optional<Sound> soundOptional = XSeriesUtil.getSound(soundStr);
        if (!soundOptional.isPresent()) {
            MessageUtil.sendMessage(player, "没有 " + soundStr + " 音效");
            return;
        }
        PlayerSchedulerUtil.playSound(player, soundOptional.get(), 1, 1);
    }

    /**
     * 净化玩家输入
     *
     * @param player  发送玩家
     * @param message 玩家输入
     * @return 净化后的消息
     * @since 3.10.0
     */
    public static @NotNull String stripColor(@NotNull Player player, @NotNull String message) {
        if (StrUtil.isEmpty(message)) {
            return message;
        }
        // 无颜色权限: 剥离全部格式
        if (!player.hasPermission(ChatConstants.CHAT_COLOR)) {
            return BaseUtil.stripColor(message);
        }
        // 无 MiniMessage 权限: 仅剥离标签, 保留传统颜色代码
        if (!player.hasPermission(ChatConstants.CHAT_MINI_MESSAGE)) {
            return BaseUtil.stripTags(message);
        }
        return message;
    }

    /**
     * 转义颜色代码与 MiniMessage 标签, 使内容原样展示而不被解析
     *
     * @param str 内容
     * @return 转义后的内容
     * @since 3.10.0
     */
    public static @NotNull String escapeText(@NotNull String str) {
        if (StrUtil.isEmpty(str)) {
            return str;
        }
        // 低版本无 MiniMessage 解析器, 只需处理 & 颜色代码
        boolean componentApi = BaseUtil.supportsComponentApi();
        StringBuilder builder = new StringBuilder(str.length());
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            // & 后插入零宽空格打断解析, 保持内容原样展示
            // 底层 parseColor 仅转换 & 后紧邻的合法颜色码, 故 & 本身得以保留
            if (c == '&') {
                builder.append(c).append(ChatConstants.ZERO_WIDTH_SPACE);
                continue;
            }
            // < 转义为字面量, 避免被当作 MiniMessage 标签
            if (componentApi && c == '<') {
                builder.append('\\').append(c);
                continue;
            }
            builder.append(c);
        }
        return builder.toString();
    }

    /**
     * 聊天校验处理
     *
     * @param player  玩家
     * @param message 消息
     * @return true 不满足条件
     */
    public static boolean chatCheck(Player player, String message) {
        // 免检权限
        if (hasBypassPermission(player)) {
            return false;
        }
        // 字数限制处理
        if (chatLengthCheck(player, message)) {
            return true;
        }
        // 内容黑名单处理
        if (blackListCheck(message)) {
            MessageUtil.sendMessage(player, BaseUtil.getLangMsg("blacklistMsg"));
            return true;
        }
        // 聊天间隔处理
        int chatTime = HandyPermissionUtil.getReverseIntNumber(player, BaseConstants.CONFIG, "chatTime");
        Long lastChatTime = ChatConstants.PLAYER_CHAT_TIME.get(player.getUniqueId());
        if (lastChatTime != null) {
            long keepAlive = (System.currentTimeMillis() - lastChatTime) / 1000L;
            if (keepAlive < chatTime) {
                String waitTimeMsg = BaseUtil.getLangMsg("chatTime").replace("${chatTime}", (chatTime - keepAlive) + "");
                MessageUtil.sendMessage(player, waitTimeMsg);
                return true;
            }
        }
        // 重复或相似聊天处理
        if (repeatChatCheck(player, message)) {
            return true;
        }
        ChatConstants.PLAYER_CHAT_TIME.put(player.getUniqueId(), System.currentTimeMillis());
        return false;
    }

    /**
     * 聊天字数校验
     * 颜色代码与 MiniMessage 标签不计入
     *
     * @param player  玩家
     * @param message 消息
     * @return true 超过字数限制
     * @since 3.10.4
     */
    public static boolean chatLengthCheck(@NotNull Player player, @NotNull String message) {
        int chatLength = BaseConstants.CONFIG.getInt("chatLength", 0);
        if (chatLength <= 0) {
            return false;
        }
        // 剥离颜色代码与 MiniMessage 标签后再计算字数
        String plainText = BaseUtil.stripColor(message);
        if (plainText.length() <= chatLength) {
            return false;
        }
        MessageUtil.sendMessage(player, BaseUtil.getLangMsg("chatLengthMsg").replace("${chatLength}", chatLength + ""));
        return true;
    }

    /**
     * 重复或相似聊天校验
     * 在限制时间内允许连续重复发送 repeatChat.count 次, 超出后拦截
     *
     * @param player  玩家
     * @param message 消息
     * @return true 重复或相似
     */
    public static boolean repeatChatCheck(@NotNull Player player, @NotNull String message) {
        int repeatTime = BaseConstants.CONFIG.getInt("repeatChat.time", 30);
        if (repeatTime <= 0) {
            return false;
        }
        // 允许连续重复发送的最大次数
        int maxCount = Math.max(1, BaseConstants.CONFIG.getInt("repeatChat.count", 1));
        long now = System.currentTimeMillis();
        String currentMessage = StrUtil.toLowerCase(StrUtil.deleteWhitespace(BaseUtil.stripColor(message)));
        Pair<String, Long> lastChat = ChatConstants.PLAYER_LAST_CHAT.get(player.getUniqueId());
        if (currentMessage != null && lastChat != null && now - lastChat.getValue() < repeatTime * 1000L) {
            String lastMessage = lastChat.getKey();
            int minLength = Math.max(1, BaseConstants.CONFIG.getInt("repeatChat.minLength", 4));
            int similarity = Math.max(0, Math.min(100, BaseConstants.CONFIG.getInt("repeatChat.similarity", 80)));
            boolean sameMessage = currentMessage.equals(lastMessage);
            boolean similarMessage = currentMessage.length() >= minLength && lastMessage.length() >= minLength && getSimilarity(currentMessage, lastMessage) >= similarity;
            if (sameMessage || similarMessage) {
                // 未超出允许次数则放行并累加
                int repeatCount = ChatConstants.PLAYER_REPEAT_COUNT.getOrDefault(player.getUniqueId(), 1);
                if (repeatCount < maxCount) {
                    ChatConstants.PLAYER_REPEAT_COUNT.put(player.getUniqueId(), repeatCount + 1);
                    ChatConstants.PLAYER_LAST_CHAT.put(player.getUniqueId(), Pair.of(currentMessage, now));
                    return false;
                }
                MessageUtil.sendMessage(player, BaseUtil.getLangMsg("repeatChatMsg"));
                return true;
            }
        }
        // 消息内容变化或超出限制时间, 重置重复次数
        ChatConstants.PLAYER_REPEAT_COUNT.remove(player.getUniqueId());
        ChatConstants.PLAYER_LAST_CHAT.put(player.getUniqueId(), Pair.of(currentMessage, now));
        return false;
    }

    /**
     * 是否拥有聊天免检权限
     *
     * @param player 玩家
     * @return true 免检
     * @since 3.10.7
     */
    public static boolean hasBypassPermission(@NotNull Player player) {
        return player.hasPermission(ChatConstants.CHAT_BYPASS);
    }

    /**
     * 使用编辑距离计算文本相似度
     *
     * @param first  第一段文本
     * @param second 第二段文本
     * @return 相似度百分比
     */
    static int getSimilarity(@NotNull String first, @NotNull String second) {
        int[] distance = new int[second.length() + 1];
        for (int index = 0; index <= second.length(); index++) {
            distance[index] = index;
        }
        for (int firstIndex = 1; firstIndex <= first.length(); firstIndex++) {
            int previous = distance[0];
            distance[0] = firstIndex;
            for (int secondIndex = 1; secondIndex <= second.length(); secondIndex++) {
                int current = distance[secondIndex];
                int cost = first.charAt(firstIndex - 1) == second.charAt(secondIndex - 1) ? 0 : 1;
                distance[secondIndex] = Math.min(
                        Math.min(distance[secondIndex] + 1, distance[secondIndex - 1] + 1),
                        previous + cost);
                previous = current;
            }
        }
        int maxLength = Math.max(first.length(), second.length());
        return maxLength == 0 ? 100 : (maxLength - distance[second.length()]) * 100 / maxLength;
    }

    /**
     * 黑名单控制
     *
     * @param message 消息
     * @return true 存在黑名单语言
     */
    public static boolean blackListCheck(String message) {
        List<String> blacklist = BaseConstants.CONFIG.getStringList("blacklist");
        String stripColorMessage = BaseUtil.stripColor(message);
        // 去除全部空白字符插空格绕过
        String noWhitespaceMessage = StrUtil.deleteWhitespace(stripColorMessage);
        if (CollUtil.isNotEmpty(blacklist)) {
            for (String blackMsg : blacklist) {
                if (StrUtil.isEmpty(blackMsg)) {
                    continue;
                }
                if (StrUtil.contains(noWhitespaceMessage, blackMsg)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 获取所在频道
     *
     * @param player 玩家
     * @return 频道
     */
    public static String getChannel(Player player) {
        String channel = ChatConstants.PLAYER_CHAT_CHANNEL.getOrDefault(player.getUniqueId(), ChatConstants.DEFAULT);
        // 插件频道直接返回
        if (ChatConstants.PLUGIN_CHANNEL.containsKey(channel)) {
            return channel;
        }
        // 是否有对应频道权限 如果没有权限回到默认频道
        if (!ChatConstants.DEFAULT.equals(channel) && !player.hasPermission(ChatConstants.PLAYER_CHAT_USE + channel)) {
            channel = ChatConstants.DEFAULT;
            // 缓存为频道
            ChatConstants.PLAYER_CHAT_CHANNEL.put(player.getUniqueId(), channel);
        }
        // 频道是否开启
        if (StrUtil.isEmpty(ChannelUtil.isChannelEnable(channel))) {
            return ChatConstants.DEFAULT;
        }
        return channel;
    }

}
