package com.splitscreenx.auto.ui;

class GeometryTest {
    public static void main(String[] args) {
        int count=0;
        for (int width=320;width<=4096;width++)
            for(int divider : new int[]{24,36,48,60,72,96}) {
                int free=width-divider;
                int map=PanelGeometry.mapPixels(free), media=free-map;
                if(map<=0 || media<=map || Math.abs(media-2*map)>1 || map+divider+media!=width)
                    throw new AssertionError(width+" / "+divider);
                count++;
            }
        System.out.println(count+" geometry checks passed");
    }
}
