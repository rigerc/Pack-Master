package com.packmaster.forge.dumper.misc;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.packmaster.common.categorize.Categorizer;
import com.packmaster.forge.dumper.AbstractRegistryDumper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import com.packmaster.neoforge.compat.ForgeRegistries;

import java.util.*;

public class MobEffectDumper extends AbstractRegistryDumper<MobEffect> {

    private static final String[] CATEGORIES = {"beneficial", "harmful", "neutral"};

    @Override
    public String getDatasetId() { return "mob_effects"; }

    @Override
    public String getDescription() {
        return "All registered mob/status effects with attribute modifiers. Categories: beneficial, harmful, neutral.";
    }

    @Override
    protected Map<ResourceLocation, MobEffect> getEntries() {
        Map<ResourceLocation, MobEffect> entries = new LinkedHashMap<>();
        for (var entry : ForgeRegistries.MOB_EFFECTS.getEntries()) {
            entries.put(entry.getKey().location(), entry.getValue());
        }
        return entries;
    }

    @Override
    protected JsonObject serializeEntry(ResourceLocation id, MobEffect effect) {
        JsonObject json = new JsonObject();
        json.addProperty("id", id.toString());
        json.addProperty("namespace", id.getNamespace());
        json.addProperty("path", id.getPath());

        try {
            json.addProperty("display_name", effect.getDisplayName().getString());
        } catch (Exception e) {
            json.addProperty("display_name", id.getPath());
        }

        json.addProperty("category", effect.getCategory().name());
        json.addProperty("color", String.format("#%06X", effect.getColor()));
        json.addProperty("is_instanteneous", effect.isInstantenous());
        json.addProperty("description_id", effect.getDescriptionId());

        // Attribute templates are data-driven and are expanded for a representative amplifier.
        JsonArray modsArr = new JsonArray();
        effect.createModifiers(0, (attributeHolder, modifier) -> {
            JsonObject modJson = new JsonObject();
            String attributeId = attributeHolder.unwrapKey()
                    .map(key -> key.location().toString())
                    .orElse(attributeHolder.value().getDescriptionId());
            modJson.addProperty("attribute", attributeId);
            modJson.addProperty("amount", modifier.amount());
            modJson.addProperty("operation", modifier.operation().name().toLowerCase(Locale.ROOT));
            modJson.addProperty("modifier_id", modifier.id().toString());
            modsArr.add(modJson);
        });
        if (!modsArr.isEmpty()) json.add("attribute_modifiers", modsArr);

        json.addProperty("effect_class", effect.getClass().getName());

        return json;
    }

    @Override
    protected Categorizer<MobEffect> getCategorizer() {
        return new Categorizer<>() {
            @Override
            public String categorize(MobEffect effect) {
                return switch (effect.getCategory()) {
                    case BENEFICIAL -> "beneficial";
                    case HARMFUL -> "harmful";
                    case NEUTRAL -> "neutral";
                };
            }

            @Override
            public String[] getKnownCategories() { return CATEGORIES; }
        };
    }
}
