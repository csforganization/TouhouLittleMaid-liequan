import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawBone;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawCube;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawFace;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawGeometry;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawTexture;

import java.nio.file.Path;

/** Generate a small, self-contained inspection fixture with Showcase's own upload writer. */
public final class YsmLookFixture {
    private static void box(RawBone bone, float cx, float cy, float cz, float x, float y, float z, float u) {
        RawCube cube = new RawCube();
        float[] offset = {cx, cy, cz}, extent = {x, y, z};
        for (int axis = 0; axis < 3; axis++) {
            int a = (axis + 1) % 3, b = (axis + 2) % 3;
            for (int sign : new int[]{-1, 1}) {
                var face = new RawFace();
                face.normal[axis] = sign;
                for (int i = 0; i < 4; i++) {
                    var p = face.positions[i];
                    p[axis] = offset[axis] + sign * extent[axis];
                    p[a] = offset[a] + sign * (i == 0 || i == 3 ? -1 : 1) * extent[a];
                    p[b] = offset[b] + (i < 2 ? -1 : 1) * extent[b];
                    for (int j = 0; j < p.length; j++) p[j] /= 16.0f;
                    face.u[i] = u;
                    face.v[i] = 0.5f;
                }
                cube.faces.add(face);
            }
        }
        bone.cubes.add(cube);
    }

    public static void main(String[] args) throws Exception {
        var model = new RawYsmModel();
        model.properties.defaultTexture = "mint";
        var main = new RawGeometry();
        main.modelType = 1;
        model.mainEntity.mainModel = main;
        var root = new RawBone();
        root.name = "root";
        main.bones.add(root);
        box(root, 0, 18, 0, 7, 6, 6, 0.125f);
        box(root, 0, 7, 0, 4, 5, 3, 0.375f);
        for (int i : new int[]{-1, 1}) {
            box(root, i * 4, 25, 0, 2, 2, 2, 0.125f);
            box(root, i * 3, 19, -6, 1, 1.5f, 0.6f, 0.625f);
            box(root, i * 2.5f, 1.25f, 0, 2, 1.25f, 2.5f, 0.125f);
            box(root, i * 5.5f, 8, 0, 1.5f, 3, 1.5f, 0.125f);
        }
        box(root, 0, 16, -6, 1, 0.75f, 0.6f, 0.875f);
        var texture = new RawTexture();
        texture.name = "mint";
        texture.width = 4;
        texture.height = 1;
        texture.imageFormat = -1;
        texture.data = new byte[]{36, (byte) 209, (byte) 169, -1, -1, -1, -1, -1, 40, 59, 73, -1, -1, 106, 53, -1};
        model.mainEntity.textures.put(texture.name, texture);
        var d = LookPackage.pack(model, Path.of(args[0]), 8 * 1024 * 1024);
        System.out.println(d.sha256() + " " + d.packedBytes() + " " + d.unpackedBytes());
    }
}
