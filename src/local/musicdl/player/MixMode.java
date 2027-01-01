package local.musicdl.player;

final class MixMode {
    static final int PLAYER = 0, MEDIA = 1, ALL = 2;
    static final String[] LABELS = {"仅 musicdl", "排除通话", "全部可用"};
    static final String[] DETAILS = {
        "仅发送 musicdl 的音乐，暂停时只传人声。",
        "发送全手机可采集的媒体、游戏和提示声，排除标记为通话的声音。个别游戏可能把语音当媒体。",
        "可能包含对方声音和通知，产生回声。请征得对方同意并戴耳机。系统保护的音频不会送出。"
    };
    static int valid(int value) { return value == MEDIA || value == ALL ? value : PLAYER; }
}
