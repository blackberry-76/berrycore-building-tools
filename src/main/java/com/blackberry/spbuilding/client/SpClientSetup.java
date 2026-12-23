package com.blackberry.spbuilding.client;

import com.blackberry.spbuilding.SpBuilding;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

// Bus.MOD + Dist.CLIENT → 這個 class 只在 client 端被載入
@EventBusSubscriber(modid = SpBuilding.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class SpClientSetup {

    private SpClientSetup() {}

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        SpEditorClient.register(event);
    }
}
