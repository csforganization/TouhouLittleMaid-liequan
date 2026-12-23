import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.Scanner;

/** Plain Java, no Fabric. Replay the first face of four real cow lanes from coordinates in storage.
 * ProjectileUtil.computeMargin and AbstractArrow's air drag are taken from the 26.2 bytecode.
 * The control freezes the margin for one step without changing the trajectory or vanilla clip(). */
public final class TridentClip {
    public static void main(String[] args) {
        try (var in = new Scanner(System.in).useLocale(Locale.ROOT)) {
            while (in.hasNext()) {
                String label = in.next();
                int tick = in.nextInt();
                var pos = vector(in);
                var speed = vector(in);
                var bounds = new AABB(vector(in), vector(in));
                float last = 0;
                boolean skipped = false, hit = false;
                while (pos.x < 14) {
                    float margin = Math.max(0, Math.min(0.3F, (++tick - 2) / 20F));
                    var box = bounds.inflate(margin);
                    var next = pos.add(speed);
                    if (box.clip(pos, next).isPresent()) {
                        hit = true;
                        break;
                    }
                    if (box.contains(pos) && bounds.inflate(last).clip(pos, next).isPresent()) {
                        System.out.printf(Locale.ROOT, "GAP %s tick=%d prior=%.6f x=%.6f current=%.6f%n",
                                label, tick, bounds.minX - last, pos.x, box.minX);
                        skipped = true;
                    }
                    pos = next;
                    speed = speed.scale(0.99F);
                    last = margin;
                }
                System.out.println("CLIP " + label + " " + hit + " " + skipped);
            }
        }
    }

    private static Vec3 vector(Scanner in) {
        return new Vec3(in.nextDouble(), in.nextDouble(), in.nextDouble());
    }
}
