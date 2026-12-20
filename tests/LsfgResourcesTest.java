package cn.filmflow.lab;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;

public final class LsfgResourcesTest {
    private static void reject(byte[] invalid) {
        try {
            LsfgResources.parse(invalid);
            throw new AssertionError("Invalid input accepted");
        } catch (IOException expected) {
            assert expected.getMessage() != null && !expected.getMessage().isEmpty();
        }
    }

    private static void corrupt(ByteBuffer data, int pos, int value) {
        int saved = data.getInt(pos);
        data.putInt(pos, value);
        reject(data.array());
        data.putInt(pos, saved);
    }

    public static void main(String[] args) throws Exception {
        File file = new File(args[0]);
        byte[][] resources = LsfgResources.read(file);
        assert resources.length == 25;
        byte[][] four = LsfgResources.read(file,true);
        assert four.length == 32;
        byte[] modified = Files.readAllBytes(file.toPath());
        int pos = 0;
        while(pos<=modified.length-four[0].length &&
                !Arrays.equals(modified,pos,pos+four[0].length,four[0],0,four[0].length))pos++;
        assert pos<=modified.length-four[0].length;
        modified[pos+four[0].length-1]^=1;
        try{
            LsfgResources.parse(modified,true);
            throw new AssertionError("changed 4.0 program accepted");
        }catch(IOException expected){assert expected.getMessage().contains("401");}
        assert LsfgResources.parse(modified).length==25;
        System.out.println("Verified 32 LSFG 4.0 programs and independent tamper rejection.");
        MessageDigest combined = MessageDigest.getInstance("SHA-256");
        int bytes = 0;
        for (byte[] shader : resources) {
            assert shader[0]=='D' && shader[1]=='X' && shader[2]=='B' && shader[3]=='C';
            combined.update(shader);
            bytes += shader.length;
        }
        StringBuilder digest = new StringBuilder();
        for (byte b : combined.digest()) digest.append(String.format("%02x", b & 255));
        assert bytes == 607360;
        assert digest.toString().equals("82f9e327a82b39c1429c60a157b8fd3b63e0ab6496fa4258b588250fde939044");

        // Modify only this in-memory copy, never the installed DLL.
        byte[] image = Files.readAllBytes(file.toPath());
        ByteBuffer data = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN);
        reject(new byte[0]);
        reject(Arrays.copyOf(image, 64));
        reject(Arrays.copyOf(image, image.length / 2));
        reject(new byte[LsfgResources.MAX_BYTES+1]);
        corrupt(data, 0, 0);
        corrupt(data, 60, -1);
        int pe = data.getInt(60);
        corrupt(data, pe, 0);
        corrupt(data, pe + 24 + 128, -1);
        corrupt(data, pe + 24 + 132, -1);
        // Change only the body, retaining DXBC magic, offsets and length.
        byte[] first = resources[0];
        int match = -1;
        for (int i=0; i<=image.length-first.length; i++) {
            if (image[i]==first[0] && Arrays.equals(image,i,i+first.length,first,0,first.length)) {
                match=i;
                break;
            }
        }
        assert match>=0;
        image[match+first.length-1] ^= 1;
        reject(image);
        System.out.println("Verified 25 LSFG 3.1 shaders, ID order, bounds and tamper rejection.");
    }
}
