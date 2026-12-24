package club.sitmc.sitSegment;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;

/**
 * 排行榜榜牌：保存各地图已放置榜牌的位置与实体 UUID，并按成绩与附近玩家刷新悬浮文字。
 * <p>
 * 榜牌记录写在配置键 {@code boards} 下，结构为 {@code boards.<世界名>.<序号>.{x,y,z,uuid}}。
 */
public class LeaderboardBoardManager {
    private static final String CONFIG_KEY = "boards";
    private static final int TOP_SIZE = 10;
    private static final double NEARBY_RADIUS = 10.0D;
    private static final String SEPARATOR = "----------------";
    private static final String TITLE_SUFFIX = " \u6392\u884c\u699c";
    private static final String EMPTY_TEXT = "\u6682\u65e0\u8bb0\u5f55";
    private static final String COMPLETION_PREFIX = "\u5b8c\u6210\u4eba\u6570\uff1a";

    private final ParkourManager manager;
    private final Map<String, List<Board>> boards = new HashMap<>();
    private final NamespacedKey boardKey;
    private final List<UUID> pendingCleanup = new ArrayList<>();

    public LeaderboardBoardManager(ParkourManager manager) {
        this.manager = manager;
        this.boardKey = new NamespacedKey(manager.getPlugin(), "leaderboard_board");
    }

    /**
     * 从配置读回榜牌记录，并按记录位置恢复显示。
     */
    public void load(FileConfiguration config) {
        boards.clear();
        // 待处理的清理扫描结果不跨重启或重载保留。
        pendingCleanup.clear();
        ConfigurationSection section = config.getConfigurationSection(CONFIG_KEY);
        if (section != null) {
            for (String worldName : section.getKeys(false)) {
                ConfigurationSection worldSection = section.getConfigurationSection(worldName);
                if (worldSection == null) {
                    continue;
                }
                List<Board> worldBoards = new ArrayList<>();
                for (String key : worldSection.getKeys(false)) {
                    if (!worldSection.isSet(key + ".x") || !worldSection.isSet(key + ".y") || !worldSection.isSet(key + ".z")) {
                        continue;
                    }
                    double x = worldSection.getDouble(key + ".x");
                    double y = worldSection.getDouble(key + ".y");
                    double z = worldSection.getDouble(key + ".z");
                    String uuidText = worldSection.getString(key + ".uuid");
                    UUID entityId = null;
                    if (uuidText != null && !uuidText.isEmpty()) {
                        try {
                            entityId = UUID.fromString(uuidText);
                        } catch (IllegalArgumentException ex) {
                            entityId = null;
                        }
                    }
                    worldBoards.add(new Board(worldName, x, y, z, entityId, true));
                }
                if (!worldBoards.isEmpty()) {
                    boards.put(worldName, worldBoards);
                }
            }
        }
        updateAll();
    }

    /**
     * 把当前榜牌记录写入配置。
     */
    public void save(FileConfiguration config) {
        config.set(CONFIG_KEY, null);
        for (Map.Entry<String, List<Board>> entry : boards.entrySet()) {
            String basePath = CONFIG_KEY + "." + entry.getKey();
            int index = 0;
            for (Board board : entry.getValue()) {
                String boardPath = basePath + "." + index;
                config.set(boardPath + ".x", board.x);
                config.set(boardPath + ".y", board.y);
                config.set(boardPath + ".z", board.z);
                if (board.entityId != null) {
                    config.set(boardPath + ".uuid", board.entityId.toString());
                }
                index++;
            }
        }
    }

    /**
     * 插件停用：只清空内存记录，槽位实体作为持久实体保留，重启后按记录恢复。
     */
    public void shutdown() {
        boards.clear();
        pendingCleanup.clear();
    }

    /**
     * 放置一块榜牌：位置对齐到执行者脚下方块的中心。
     */
    public void addBoard(Player player) {
        if (player == null) {
            return;
        }
        Location location = normalizeLocation(player.getLocation());
        Board board = new Board(location.getWorld().getName(), location.getX(), location.getY(), location.getZ(), null, false);
        boards.computeIfAbsent(board.worldName, key -> new ArrayList<>()).add(board);
        updateBoard(board);
        manager.save();
        manager.getMessages().send(player, "\u0026a\u5df2\u653e\u7f6e\u6392\u884c\u699c\u699c\u724c\u3002");
    }

    /**
     * 移除当前世界离执行者最近的一块榜牌。
     */
    public void removeNearestBoard(Player player) {
        if (player == null) {
            return;
        }
        String worldName = player.getWorld().getName();
        List<Board> worldBoards = boards.get(worldName);
        if (worldBoards == null || worldBoards.isEmpty()) {
            manager.getMessages().send(player, "\u0026c\u5f53\u524d\u4e16\u754c\u6ca1\u6709\u6392\u884c\u699c\u699c\u724c\u3002");
            return;
        }
        Location playerLocation = player.getLocation();
        Board nearest = null;
        double bestDistance = Double.MAX_VALUE;
        for (Board board : worldBoards) {
            double dx = board.x - playerLocation.getX();
            double dy = board.y - playerLocation.getY();
            double dz = board.z - playerLocation.getZ();
            double distance = dx * dx + dy * dy + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                nearest = board;
            }
        }
        if (nearest == null) {
            manager.getMessages().send(player, "\u0026c\u5f53\u524d\u4e16\u754c\u6ca1\u6709\u6392\u884c\u699c\u699c\u724c\u3002");
            return;
        }
        worldBoards.remove(nearest);
        if (worldBoards.isEmpty()) {
            boards.remove(worldName);
        }
        removeEntity(nearest);
        manager.save();
        manager.getMessages().send(player, "\u0026a\u5df2\u79fb\u9664\u6700\u8fd1\u7684\u6392\u884c\u699c\u699c\u724c\u3002");
    }

    /**
     * 列出当前世界所有榜牌的位置坐标。
     */
    public void listBoards(Player player) {
        if (player == null) {
            return;
        }
        List<Board> worldBoards = boards.get(player.getWorld().getName());
        if (worldBoards == null || worldBoards.isEmpty()) {
            manager.getMessages().send(player, "\u0026c\u5f53\u524d\u4e16\u754c\u6ca1\u6709\u6392\u884c\u699c\u699c\u724c\u3002");
            return;
        }
        manager.getMessages().send(player, "\u0026f\u5f53\u524d\u4e16\u754c\u699c\u724c:");
        for (Board board : worldBoards) {
            manager.getMessages().send(player, "\u0026f- " + formatCoordinates(board));
        }
    }

    /**
     * 扫描残留榜牌实体：只统计带本项目榜牌标记、却没有对应榜牌记录的悬浮文字实体，不删除任何实体。
     *
     * @param player         执行者，省略世界名时用其所在世界
     * @param requestedWorld 要扫描的世界名，为 {@code null} 时用执行者所在世界
     */
    public void scanResidual(Player player, String requestedWorld) {
        if (player == null) {
            return;
        }
        World world;
        if (requestedWorld == null) {
            world = player.getWorld();
        } else {
            world = Bukkit.getWorld(requestedWorld);
            if (world == null) {
                manager.getMessages().send(player, "&c找不到世界 " + requestedWorld + "。");
                return;
            }
        }
        List<UUID> found = new ArrayList<>();
        // 只遍历已加载区块，扫描过程不加载任何区块。
        for (Chunk chunk : world.getLoadedChunks()) {
            for (Entity entity : chunk.getEntities()) {
                if (!(entity instanceof TextDisplay display) || !isBoardMarked(display)) {
                    continue;
                }
                if (hasBoardRecord(entity, world.getName())) {
                    continue;
                }
                found.add(entity.getUniqueId());
            }
        }
        pendingCleanup.clear();
        pendingCleanup.addAll(found);
        if (found.isEmpty()) {
            if (requestedWorld == null) {
                manager.getMessages().send(player, "&a当前世界没有残留榜牌实体。");
            } else {
                manager.getMessages().send(player, "&a世界 " + world.getName() + " 没有残留榜牌实体。");
            }
            return;
        }
        manager.getMessages().send(player, "&e发现 " + found.size()
                + " 个残留榜牌实体，执行 /sitpk board cleanup confirm 清理，或 /sitpk board cleanup cancel 取消。");
    }

    /**
     * 确认清理：只删除最近一次扫描列出且仍带榜牌标记的残留实体。
     */
    public void confirmCleanup(Player player) {
        if (player == null) {
            return;
        }
        if (pendingCleanup.isEmpty()) {
            manager.getMessages().send(player, "&c没有待清理的榜牌扫描结果，请先执行 /sitpk board cleanup。");
            return;
        }
        int removed = 0;
        for (UUID entityId : pendingCleanup) {
            Entity entity = Bukkit.getEntity(entityId);
            if (entity instanceof TextDisplay display && isBoardMarked(display)) {
                entity.remove();
                removed++;
            }
        }
        pendingCleanup.clear();
        manager.getMessages().send(player, "&a已清理 " + removed + " 个残留榜牌实体。");
    }

    /**
     * 取消清理：清空待处理的扫描结果，不删除任何实体。
     */
    public void cancelCleanup(Player player) {
        if (player == null) {
            return;
        }
        if (pendingCleanup.isEmpty()) {
            manager.getMessages().send(player, "&c没有待清理的榜牌扫描结果，请先执行 /sitpk board cleanup。");
            return;
        }
        pendingCleanup.clear();
        manager.getMessages().send(player, "&a已取消榜牌清理。");
    }

    private boolean hasBoardRecord(Entity entity, String worldName) {
        List<Board> worldBoards = boards.get(worldName);
        if (worldBoards == null || worldBoards.isEmpty()) {
            return false;
        }
        Location location = entity.getLocation();
        for (Board board : worldBoards) {
            if (entity.getUniqueId().equals(board.entityId)) {
                return true;
            }
            if (Math.abs(location.getX() - board.x) < 2.0D
                    && Math.abs(location.getY() - board.y) < 2.0D
                    && Math.abs(location.getZ() - board.z) < 2.0D) {
                return true;
            }
        }
        return false;
    }

    private boolean isBoardMarked(TextDisplay display) {
        return display.getPersistentDataContainer().has(boardKey, PersistentDataType.BYTE);
    }

    private void markDisplay(TextDisplay display) {
        if (display == null) {
            return;
        }
        display.getPersistentDataContainer().set(boardKey, PersistentDataType.BYTE, (byte) 1);
    }

    /**
     * 刷新全部榜牌（成绩变化、附近玩家变化或重载后调用）。
     */
    public void updateAll() {
        for (List<Board> worldBoards : boards.values()) {
            for (Board board : worldBoards) {
                updateBoard(board);
            }
        }
    }

    /**
     * 刷新某张地图的全部榜牌。
     */
    public void updateWorld(String worldName) {
        List<Board> worldBoards = boards.get(worldName);
        if (worldBoards == null) {
            return;
        }
        for (Board board : worldBoards) {
            updateBoard(board);
        }
    }

    private void updateBoard(Board board) {
        World world = Bukkit.getWorld(board.worldName);
        if (world == null) {
            // 世界未加载：不生成实体，等世界加载或执行 /sitpk reload 后按记录位置补回。
            return;
        }
        if (!board.spawned) {
            if (!restoreDisplay(world, board)) {
                return;
            }
            board.spawned = true;
        } else if (board.entityId != null && !(Bukkit.getEntity(board.entityId) instanceof TextDisplay)) {
            // 实体暂不可见（区块未加载）或已被手动清除：等重载时按记录恢复。
            return;
        }
        List<DisplayLine> lines = buildLines(board, world);
        StringBuilder signature = new StringBuilder();
        for (DisplayLine line : lines) {
            signature.append(line.text).append('\n');
        }
        String rendered = signature.toString();
        if (rendered.equals(board.renderedText)) {
            return;
        }
        TextDisplay display = resolveDisplay(board);
        if (display == null) {
            return;
        }
        Component content = Component.empty();
        for (int i = 0; i < lines.size(); i++) {
            DisplayLine line = lines.get(i);
            if (i > 0) {
                content = content.append(Component.newline());
            }
            content = content.append(line.bold
                    ? Component.text(line.text, line.color, TextDecoration.BOLD)
                    : Component.text(line.text, line.color));
        }
        markDisplay(display);
        display.text(content);
        board.renderedText = rendered;
    }

    private boolean restoreDisplay(World world, Board board) {
        Location location = new Location(world, board.x, board.y, board.z);
        world.getChunkAt(location);
        if (board.entityId != null) {
            Entity recorded = Bukkit.getEntity(board.entityId);
            if (recorded instanceof TextDisplay) {
                return true;
            }
        }
        if (!board.restored) {
            // 新放置的榜牌：直接生成属于自己的实体，不复用附近的其它榜牌。
            TextDisplay display = world.spawn(location, TextDisplay.class, this::configureDisplay);
            board.entityId = display.getUniqueId();
            return true;
        }
        // 记录中的实体不存在（世界刚加载或实体被清除）：优先复用该位置已有的榜牌实体。
        for (Entity nearby : world.getNearbyEntities(location, 1.5D, 1.5D, 1.5D)) {
            if (nearby instanceof TextDisplay display && isBoardDisplay(display)) {
                board.entityId = display.getUniqueId();
                return true;
            }
        }
        TextDisplay display = world.spawn(location, TextDisplay.class, this::configureDisplay);
        board.entityId = display.getUniqueId();
        return true;
    }

    private boolean isBoardDisplay(TextDisplay display) {
        Component text = display.text();
        if (text == null) {
            return false;
        }
        return PlainTextComponentSerializer.plainText().serialize(text).contains(TITLE_SUFFIX.trim());
    }

    private TextDisplay resolveDisplay(Board board) {
        if (board.entityId == null) {
            return null;
        }
        Entity entity = Bukkit.getEntity(board.entityId);
        return entity instanceof TextDisplay display ? display : null;
    }

    private void removeEntity(Board board) {
        if (board.entityId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(board.entityId);
        if (entity != null) {
            entity.remove();
        }
        board.entityId = null;
    }

    private List<DisplayLine> buildLines(Board board, World world) {
        List<DisplayLine> lines = new ArrayList<>();
        lines.add(new DisplayLine(board.worldName + TITLE_SUFFIX, NamedTextColor.GOLD, true));
        List<RecordEntry> top = manager.getTopRecords(board.worldName, TOP_SIZE);
        if (top.isEmpty()) {
            lines.add(new DisplayLine(EMPTY_TEXT, NamedTextColor.WHITE, false));
            return lines;
        }
        int rank = 1;
        for (RecordEntry entry : top) {
            lines.add(new DisplayLine(rank + ". " + entry.getName() + " - " + manager.formatDuration(entry.getTimeMs()),
                    NamedTextColor.WHITE, false));
            rank++;
        }
        lines.add(new DisplayLine(COMPLETION_PREFIX + manager.getRecordCount(board.worldName),
                NamedTextColor.GRAY, false));
        Player nearest = findNearestPlayer(board, world);
        if (nearest != null) {
            int playerRank = manager.getPlayerRank(board.worldName, nearest.getUniqueId());
            if (playerRank > TOP_SIZE) {
                RecordEntry own = manager.getRecord(board.worldName, nearest.getUniqueId());
                if (own != null) {
                    lines.add(new DisplayLine(SEPARATOR, NamedTextColor.GRAY, false));
                    lines.add(new DisplayLine(playerRank + ". " + own.getName() + " - "
                            + manager.formatDuration(own.getTimeMs()), NamedTextColor.WHITE, false));
                }
            }
        }
        return lines;
    }

    private Player findNearestPlayer(Board board, World world) {
        Player nearest = null;
        double bestDistance = Double.MAX_VALUE;
        for (Player player : world.getPlayers()) {
            Location location = player.getLocation();
            double dx = Math.abs(location.getX() - board.x);
            double dy = Math.abs(location.getY() - board.y);
            double dz = Math.abs(location.getZ() - board.z);
            if (dx > NEARBY_RADIUS || dy > NEARBY_RADIUS || dz > NEARBY_RADIUS) {
                continue;
            }
            double distance = dx * dx + dy * dy + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                nearest = player;
            }
        }
        return nearest;
    }

    private String formatCoordinates(Board board) {
        return (int) Math.floor(board.x) + ", " + (int) Math.floor(board.y) + ", " + (int) Math.floor(board.z);
    }

    private Location normalizeLocation(Location location) {
        Location block = location.getBlock().getLocation();
        block.setX(block.getBlockX() + 0.5D);
        block.setY(block.getBlockY());
        block.setZ(block.getBlockZ() + 0.5D);
        return block;
    }

    private void configureDisplay(TextDisplay display) {
        display.setBillboard(Display.Billboard.CENTER);
        display.setAlignment(TextDisplay.TextAlignment.CENTER);
        display.setDefaultBackground(false);
        display.setShadowed(false);
        display.setSeeThrough(true);
        display.setGravity(false);
        display.setPersistent(true);
        markDisplay(display);
    }

    private static final class Board {
        private final String worldName;
        private final double x;
        private final double y;
        private final double z;
        private UUID entityId;
        private final boolean restored;
        private boolean spawned;
        private String renderedText;

        private Board(String worldName, double x, double y, double z, UUID entityId, boolean restored) {
            this.worldName = worldName;
            this.x = x;
            this.y = y;
            this.z = z;
            this.entityId = entityId;
            this.restored = restored;
        }
    }

    private static final class DisplayLine {
        private final String text;
        private final NamedTextColor color;
        private final boolean bold;

        private DisplayLine(String text, NamedTextColor color, boolean bold) {
            this.text = text;
            this.color = color;
            this.bold = bold;
        }
    }
}
