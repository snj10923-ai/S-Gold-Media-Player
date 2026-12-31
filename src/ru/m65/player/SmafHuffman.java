package ru.m65.player.r53beta;

import java.io.IOException;

                                                                                
final class SmafHuffman {
    private static final int CAP = 4 * 1024 * 1024;
    private static IOException invalid() { return new IOException("invalid SMAF Huffman sequence"); }
    static byte[] decode(byte[] b, int start, int end) throws IOException {
        if (start < 0 || end > b.length || end - start < 6 || end-start>CAP) throw invalid();
        long n = 0;
        for (int i=0;i<4;i++) n=(n<<8)|(b[start+i]&255);
        if(n<1 || n>CAP) throw invalid();
        Reader r=new Reader(b,start+4,end);
        int root=r.tree(0);
        byte[] output=new byte[(int)n];
        for(int i=0;i<output.length;i++) {
            int k=root;
            while(k>255)k=r.bit()==0?r.left[k-256]:r.right[k-256];
            output[i]=(byte)k;
        }
                                                                              
        if(r.end-r.pos>0)throw invalid();
        return output;
    }
    private static final class Reader {
        final byte[] b;
        final int end;
        int pos, mask, value, nodes;
        final int[] left=new int[255],right=new int[255];
        final boolean[] seen=new boolean[256];
        Reader(byte[] b,int pos,int end){this.b=b;this.pos=pos;this.end=end;}
        int bit() throws IOException {
            if(mask==0){if(pos==end)throw invalid();value=b[pos++]&255;mask=128;}
            int v=(value&mask)==0?0:1;mask>>>=1;return v;
        }
        int tree(int depth)throws IOException {
            if(depth>255)throw invalid();
            if(bit()==0){
                int v=0;for(int i=0;i<8;i++)v=(v<<1)|bit();
                if(seen[v])throw invalid();seen[v]=true;return v;
            }
            if(nodes==255)throw invalid();
            int node=nodes++;
            left[node]=tree(depth+1);right[node]=tree(depth+1);
            return 256+node;
        }
    }
}
