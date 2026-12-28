package smp.ondamazo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;

public class OndaMazo implements ModInitializer {
    // ===== NÚMEROS QUE PUEDES CAMBIAR =====
    // { caída mínima en bloques, radio, daño (2 = 1 corazón), fuerza del empujón }
    private static final double[][] NIVELES = {
        { 30, 12, 12, 1.8 },
        { 15,  7,  8, 1.3 },
        {  5,  4,  4, 0.8 },
    };
    private static final int RECARGA = 200;   // ticks (20 = 1 segundo)
    private static final int DURACION = 14;   // ticks que tarda la onda
    private static final int PIEZAS = 48;     // trozos del anillo
    private static final double INICIO = 0.5; // radio inicial
    // ======================================

    private final Map<UUID, Long> recargas = new HashMap<>();
    private final List<Onda> ondas = new ArrayList<>();
    private int contador = 0;

    private static class Onda {
        ServerLevel nivel;
        ServerPlayer autor;
        double x, y, z, radio, dano, fuerza;
        int id, edad = 0;
        final Set<UUID> golpeados = new HashSet<>();
    }

    @Override
    public void onInitialize() {
        AttackEntityCallback.EVENT.register((player, world, hand, target, hit) -> {
            if (player instanceof ServerPlayer autor && world instanceof ServerLevel nivel
                    && target instanceof LivingEntity
                    && !autor.isSpectator() && !autor.isFallFlying()
                    && autor.getItemInHand(hand).is(Items.MACE)) {
                crearOnda(nivel, autor, target);
            }
            return InteractionResult.PASS;
        });
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
    }

    private void crearOnda(ServerLevel nivel, ServerPlayer autor, Entity objetivo) {
        double[] datos = null;
        for (double[] n : NIVELES) {
            if (autor.fallDistance >= n[0]) { datos = n; break; }
        }
        if (datos == null) return;

        long ahora = nivel.getServer().getTickCount();
        Long listo = recargas.get(autor.getUUID());
        if (listo != null && ahora < listo && listo - ahora <= RECARGA) return;
        recargas.put(autor.getUUID(), ahora + RECARGA);

        Onda o = new Onda();
        o.nivel = nivel;
        o.autor = autor;
        o.x = objetivo.getX();
        o.y = objetivo.getY();
        o.z = objetivo.getZ();
        o.radio = datos[1];
        o.dano = datos[2];
        o.fuerza = datos[3];
        o.id = ++contador;
        o.golpeados.add(autor.getUUID());
        o.golpeados.add(objetivo.getUUID()); // este ya recibe el golpe del mazo
        ondas.add(o);

        for (int i = 0; i < PIEZAS; i++) {
            invocar(o, i, "b", "minecraft:white_stained_glass", 0.0, 0.6);  // pared transparente
            invocar(o, i, "s", "minecraft:white_concrete", 0.6, 0.07);      // borde blanco
        }
        comando(o, String.format(Locale.ROOT,
                "playsound minecraft:item.mace.smash_ground_heavy player @a %.2f %.2f %.2f 3 0.6",
                o.x, o.y, o.z));
    }

    private void invocar(Onda o, int i, String tipo, String bloque, double altura, double alto) {
        comando(o, String.format(Locale.ROOT,
                "summon minecraft:block_display %.3f %.3f %.3f {block_state:{Name:\"%s\"},"
                + "Tags:[\"onda_mazo\",\"om%d\",\"om%d_%s%d\"],brightness:{sky:15,block:15},"
                + "view_range:2f,transformation:%s}",
                o.x, o.y + 0.02, o.z, bloque, o.id, o.id, tipo, i,
                forma(i, INICIO, altura, alto)));
    }

    /** Posición y tamaño de un trozo del anillo para un radio dado. */
    private String forma(int i, double r, double altura, double alto) {
        double a = 2 * Math.PI * i / PIEZAS;
        double giro = -(a + Math.PI / 2);
        double largo = 2 * r * Math.tan(Math.PI / PIEZAS);
        double grosor = 0.12;
        double tx = r * Math.cos(a) - Math.cos(giro) * largo / 2 - Math.sin(giro) * grosor / 2;
        double tz = r * Math.sin(a) + Math.sin(giro) * largo / 2 - Math.cos(giro) * grosor / 2;
        return String.format(Locale.ROOT,
                "{translation:[%.4ff,%.4ff,%.4ff],left_rotation:[0f,%.5ff,0f,%.5ff],"
                + "scale:[%.4ff,%.4ff,%.4ff],right_rotation:[0f,0f,0f,1f]}",
                tx, altura, tz, Math.sin(giro / 2), Math.cos(giro / 2), largo, alto, grosor);
    }

    private void tick(MinecraftServer server) {
        ondas.removeIf(o -> {
            o.edad++;
            if (o.edad == 2) expandir(o);
            if (o.edad > 2) golpear(o);
            if (o.edad >= DURACION + 4) {
                comando(o, "kill @e[type=minecraft:block_display,tag=om" + o.id + "]");
                return true;
            }
            return false;
        });
    }

    private void expandir(Onda o) {
        for (int i = 0; i < PIEZAS; i++) {
            animar(o, i, "b", 0.0, 0.6);
            animar(o, i, "s", 0.6, 0.07);
        }
    }

    private void animar(Onda o, int i, String tipo, double altura, double alto) {
        comando(o, String.format(Locale.ROOT,
                "data merge entity @e[type=minecraft:block_display,tag=om%d_%s%d,limit=1] "
                + "{start_interpolation:0,interpolation_duration:%d,transformation:%s}",
                o.id, tipo, i, DURACION, forma(i, o.radio, altura, alto)));
    }

    /** Daña y empuja a cada enemigo justo cuando el anillo le alcanza. */
    private void golpear(Onda o) {
        double actual = INICIO + (o.radio - INICIO) * Math.min(1.0, (o.edad - 2) / (double) DURACION);
        AABB zona = new AABB(o.x - actual, o.y - 2, o.z - actual, o.x + actual, o.y + 3, o.z + actual);

        for (LivingEntity e : o.nivel.getEntitiesOfClass(LivingEntity.class, zona,
                e -> e.isAlive() && !(e instanceof ArmorStand) && !o.golpeados.contains(e.getUUID()))) {
            double dx = e.getX() - o.x;
            double dz = e.getZ() - o.z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist > actual) continue;
            o.golpeados.add(e.getUUID());

            double factor = 1.0 - 0.5 * (dist / o.radio); // menos fuerte cuanto más lejos
            if (!e.hurtServer(o.nivel, o.nivel.damageSources().playerAttack(o.autor),
                    (float) (o.dano * factor))) continue;

            double nx = dist < 0.01 ? 0 : dx / dist;
            double nz = dist < 0.01 ? 0 : dz / dist;
            e.setDeltaMovement(nx * o.fuerza * factor, 0.35 + 0.35 * o.fuerza * factor,
                    nz * o.fuerza * factor);
            e.hurtMarked = true;
            comando(o, String.format(Locale.ROOT,
                    "particle minecraft:poof %.2f %.2f %.2f 0.3 0.1 0.3 0.05 12 force",
                    e.getX(), e.getY() + 0.1, e.getZ()));
        }
    }

    private void comando(Onda o, String texto) {
        MinecraftServer server = o.nivel.getServer();
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(o.nivel).withSuppressedOutput(), texto);
    }
}
