package cn.epicmc.example;

import org.bukkit.Material;
import org.bukkit.configuration.InvalidConfigurationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class WasherTest {
    @Test void readsFreshConfigurationAndRejectsMalformedOrImpossibleRecipes(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("config.yml");
        Files.writeString(file, "nuggets: 7\nenergy-per-step: 12\n");
        var recipe = WasherPlugin.readRecipe(file.toFile());
        assertEquals(7, recipe.outputs().get(Material.IRON_NUGGET));
        assertEquals(12, recipe.energyPerStep());
        for (String yaml : new String[]{"nuggets: [", "nuggets: 65\nenergy-per-step: 10",
                "nuggets: 9\nenergy-per-step: 4001", "nuggets: 2.5\nenergy-per-step: 0", "nuggets: 5"}) {
            Files.writeString(file, yaml);
            assertThrows(InvalidConfigurationException.class, () -> WasherPlugin.readRecipe(file.toFile()));
        }
    }
}
