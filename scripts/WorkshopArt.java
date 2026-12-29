/*
 * Original pixel art for Create: Faults. Regenerate with JDK 21 from the project root:
 * java scripts/WorkshopArt.java
 * No runtime generation or resource extraction. Sprites use one hand-placed pixel
 * per character. Box surfaces use 1 texel per model unit unless explicitly fitted.
 */
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;

public class WorkshopArt {
    static final Path ROOT = Path.of("src/main/resources/assets/create_faults");
    static final Map<Character,Integer> SWATCH = new HashMap<>();
    static final Map<String,BufferedImage> gallery = new LinkedHashMap<>();
    static BufferedImage image;

    static void inks(String keys, String hex) {
        String[] colors = hex.split(" ");
        if (keys.length()!=colors.length) throw new AssertionError(keys);
        for (int i=0; i<keys.length(); i++)
            if (SWATCH.put(keys.charAt(i),Integer.parseInt(colors[i],16)|0xff000000)!=null)
                throw new IllegalArgumentException(keys);
    }

    static {
        inks("0123456789","1b171d 2b2529 3e3535 594037 76503b 986344 ba8350 da9d59 fcce76 fff1b5"); // oak and brass
        inks("abcdefgh","21232c 353440 45444d 5f5f67 7b7b80 9d9c98 c8c6b8 eee6d0"); // cast iron
        inks("ABCDEFGH","331e23 59302d 804033 a64e37 c26640 de8050 f0a86c ffd395"); // leather and copper
        inks("ijklmnop","143133 194647 216363 2e8580 45afa0 73d5b4 b2f5d9 e4fff5"); // verdigris
        inks("IJKLMN","152132 21445c 357597 57aece 87dcdf cffcf0"); // mineral blue
        inks("xyz","711e27 de4131 ff9563");
    }

    static int ink(char c) {
        if (c=='.') return 0;
        if (!SWATCH.containsKey(c)) throw new IllegalArgumentException("Unknown swatch "+c);
        return SWATCH.get(c);
    }

    static void pixel(int x,int y,char shade) { image.setRGB(x,y,ink(shade)); }
    static void fill(int x,int y,int w,int h,char shade) {
        for (int j=0;j<h;j++) for (int i=0;i<w;i++) pixel(x+i,y+j,shade);
    }
    static void draw(int x,int y,String... rows) {
        for (int j=0;j<rows.length;j++)
            for (int i=0;i<rows[j].length();i++)
                if (rows[j].charAt(i)!='.') pixel(x+i,y+j,rows[j].charAt(i));
    }
    static void blank(int w,int h) { image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB); }
    static void texture(String key) throws Exception {
        Path path=ROOT.resolve("textures/"+key+".png");
        Files.createDirectories(path.getParent());
        ImageIO.write(image,"png",path.toFile());
        var proof = new BufferedImage(image.getWidth(),image.getHeight(),BufferedImage.TYPE_INT_ARGB);
        image.copyData(proof.getRaster());
        gallery.put(key,proof);
    }
    static void model(String key,String json) throws Exception {
        Files.writeString(ROOT.resolve("models/"+key+".json"),json+"\n");
    }
    static void icon(String key,String... sprite) throws Exception {
        blank(16,16);
        if (sprite.length!=16) throw new AssertionError(key);
        for (String row:sprite) if (row.length()!=16) throw new AssertionError(key+": "+row);
        draw(0,0,sprite);
        texture("item/"+key);
        model("item/"+key,"""
            {
              "parent": "minecraft:item/generated",
              "textures": {
                "layer0": "create_faults:item/%s"
              }
            }""".formatted(key));
    }

    static void items() throws Exception {
        icon("sample_bag",
            "....00...000....",
            "...0760004700...",
            "....07867530....",
            "....0345430.....",
            "...0078876500...",
            "..0GECBBCCDE0...",
            ".0GFEDCCCDDEB0..",
            ".0GFEED2de2DC0..",
            "0GFED12ghfe2C00.",
            "0GEDC2gfedcbBCD0",
            "0FEDB1edcca1CCD0",
            "0FEDCB1111BCDDB0",
            ".0EDCCCBCDDDCB0.",
            ".0CDDCBCDDCCBA0.",
            "..00BBCCCBB000..",
            "....0000000.....");
        icon("reinforced_sample_bag",
            "....00000000....",
            "...0865655700...",
            "....08787630....",
            "...00deffed00...",
            "..0FC778876CE0..",
            ".0GECBBBCBCDEB0.",
            ".0FE5611JLJ16C0.",
            ".0E5861NMMLJ75B0",
            "0FE4751MLLKI65C0",
            "0ED4751LKJI165C0",
            "0ECC7511111165C0",
            "0DDB8866777784B0",
            "0B0g767887666g00",
            ".0edbCCCDDCCde0.",
            ".0dbcBBBBBBBcd0.",
            "..000000000000..");
        icon("product_bag",
            ".....000000.....",
            "....08655770....",
            "...0780000680...",
            "..000000000000..",
            ".0gfffgfffffde0.",
            ".0dgcbcdccdcdb0.",
            "0788887777777650",
            "086kb11111bjk760",
            "07li0hhggg01j650",
            "07k0hgggggfe0550",
            "07j0ffefeeed0440",
            "06jj00000000i450",
            "0788866655577640",
            "0f5dcc88875ccd40",
            ".0dcccb332bbcb0.",
            "..000000000000..");
        icon("diamond_charge",
            "................",
            ".....11111......",
            "....1ghhfh1.00..",
            "..11ghggfe10ML0.",
            ".1g9gff1ef1NKJ0.",
            ".1h6GG1MM1cddi0.",
            "1f6FHG1NLKJhff10",
            "1H98F6eMLJceghg0",
            "1H8GF6eKJcBFg7e0",
            ".1FG65Cde1CEF6d0",
            ".16C1NM1cBC56C0.",
            "..131MLK1d46C10.",
            "..1b1KKJ1c1Bc0..",
            "...111dcbc000...",
            "......0000......",
            "................");
        icon("bearing_blank",
            "................",
            ".....AAAAA......",
            "...AAHGFGFA.....",
            "..AHGFFEEFEAA...",
            ".AGFEECCDEEDCA..",
            ".AHECB00BBEDDA..",
            "AGFDABCD0BCECCA.",
            "AHEDABCCAACECCA.",
            "AFEDBAAAABEEBBA.",
            ".AEDDCBBCEEEBBA.",
            ".ADEEDEEDFDCBA..",
            "..ADDDDEEDCABA..",
            "...AACCCCBBAA...",
            ".....AABBAA.....",
            "................",
            "................");
        icon("precision_bushing",
            "................",
            ".....000000.....",
            "...0099987600...",
            "..098766878860..",
            ".0986aedb057740.",
            ".086aedcba06740.",
            "0985afbiijb6840.",
            "0875abiikla6860.",
            "0866abcjkka7860.",
            "06876acde578450.",
            ".07886667885450.",
            ".0467788875bd0..",
            "..0c55655bbd0...",
            "...00bddebc0....",
            ".....000000.....",
            "................");
        icon("andesite_alloy_powder",
            "................",
            "................",
            "................",
            "..........10....",
            "......11..01....",
            ".....1hg11......",
            "...11ghfgf1.....",
            "...1hgfgefd11...",
            "..1ggfdhfggef1..",
            ".1gfefggedgdf11.",
            "1gefdededcbede10",
            "01edcbcebcbdc11.",
            "..1bbccbbcbc1.00",
            ".00.11111111....",
            "................",
            "................");
        icon("workshop_manual",
            "................",
            ".......00000....",
            ".....00C786A0...",
            "...00CDDDC780...",
            ".00DEC6884CC0...",
            "0GFCD856678D0...",
            "0GFD781CC46D0...",
            "0GFD681AB68C0...",
            "0GFED866785C000.",
            "0FEED45786B0gh0.",
            "0DEDCCBAA00ghf0.",
            "0CDBBA00gghfe50.",
            "0BCA10gghffeB0..",
            ".000gggxyeB00...",
            "...0000xx00.....",
            ".......xx.......");
        icon("unfinished_machine",
            "...........00...",
            "....00....0fg0..",
            "...0gf0..0ee0...",
            "..0feec00db0....",
            "..0fedcbdbb000..",
            ".000cbcbb086760.",
            "0gfedbb0875540..",
            "0dcbb0866444b0..",
            ".00b0784bcdb0...",
            "..06865cgfgb0...",
            ".096644aedbb00..",
            "0g554dcbbcbcf0..",
            "0ecbbdbc0bde0...",
            ".00debb0.000....",
            "...0000.........",
            "................");
    }

    // Directional one-pixel bevels, recessed instrument faces and slotted screws.
    static void bevel(int x,int y,int w,int h,char high,char face,char low) {
        fill(x,y,w,h,low);
        fill(x,y,w-1,h-1,high);
        fill(x+1,y+1,w-2,h-2,face);
    }
    static void screw(int x,int y) {
        draw(x-2,y-2,".000.","0gfe0","0bab0","0edc0",".000.");
    }
    static void frame(int w,int h) {
        blank(w,h);
        bevel(1,1,w-2,h-2,'9','6','3');
        bevel(2,2,w-4,h-4,'8','5','4');
        bevel(4,4,w-8,h-8,'2','1','7');
        bevel(5,5,w-10,h-10,'e','c','a');
        for(int x=3;x<w-3;x+=8) {
            fill(x,2,Math.min(4,w-3-x),1,'7');
            fill(x,h-3,Math.min(3,w-3-x),1,'5');
        }
        for(int y=5;y<h-6;y+=9) {
            fill(2,y,1,3,'7'); fill(w-3,y,1,4,'5');
        }
        for(int i=0;i<4;i++) {
            int inset=3-i;
            fill(inset,i==0?0:i,w-inset*2,1,i==0?'0':'7');
            fill(inset,h-i-1,w-inset*2,1,i==0?'0':'4');
            pixel(inset,i,'0'); pixel(w-inset-1,i,'0');
            pixel(inset,h-i-1,'0'); pixel(w-inset-1,h-i-1,'0');
        }
        fill(0,3,1,h-6,'0'); fill(w-1,3,1,h-6,'0');
        fill(5,1,w-10,1,'9'); fill(4,2,w-8,1,'8');
        for(int x:new int[]{5,w-6})
            for(int y:new int[]{5,h-6}) screw(x,y);
    }
    static void header(int w) {
        bevel(8,6,w-16,15,'a','2','e');
        bevel(9,7,w-18,13,'6','3','1');
        fill(10,8,w-20,1,'4');
        draw(12,9,"....8....","..87877..",".7866675.",".8551554.","8761a1675",
            ".7561654.",".7567754.","..55554..","....4....");
    }
    static void slot(int x,int y,char high,char face,char low) {
        bevel(x-1,y-1,18,18,high,face,low);
        fill(x,y,16,1,high=='a'?'b':'d');
        fill(x,y+1,1,15,high=='a'?'b':'d');
    }
    static void gui() throws Exception {
        frame(292,222);
        header(292);
        bevel(10,22,272,5,'a','b','e');
        bevel(8,50,276,137,'a','b','d');
        bevel(9,190,274,24,'d','b','a');
        bevel(227,194,36,16,'a','1','d');
        for(int i=0;i<6;i++) {
            int y=53+22*i;
            bevel(10,y,272,20,'c','a','0');
            slot(12,y+2,'a','c','d');
            fill(59,y+3,1,14,'b'); fill(60,y+3,1,14,'c');
        }
        texture("gui/assay");
        frame(302,220);
        header(302);
        bevel(8,22,143,20,'d','a','a');
        bevel(8,44,143,133,'a','b','d');
        bevel(158,68,138,115,'a','b','e');
        bevel(159,69,136,13,'d','c','a');
        bevel(7,185,145,23,'d','b','a');
        bevel(158,185,138,23,'d','b','a');
        bevel(153,22,4,186,'7','5','1');
        screw(155,28); screw(155,201);
        for(int x:new int[]{13,161}) for(int j=0;j<122;j+=8) {
            fill(x+j,210,4,1,'b'); fill(x+j+1,211,4,1,'e');
        }
        texture("gui/recipes");
        blank(134,99);
        fill(0,0,134,99,'b');
        for(int i=0;i<9;i++) slot(4+19*(i%3),4+19*(i/3),'a','d','f');
        bevel(97,18,26,26,'9','7','3');
        bevel(98,19,24,24,'8','6','4');
        slot(102,23,'a','c','f');
        draw(66,25,".............7........",".............88.......",".............898......",
            ".............8798.....","899999999999997798....","8777777777777777798...",
            "76666666666666666675..","6555555555555555554...","333333333333345554....",
            ".............4544.....",".............544......",".............44.......",".............4........");
        bevel(2,61,130,36,'a','a','c');
        texture("gui/recipe_preview");
        for (boolean blend:new boolean[]{false,true}) {
            frame(212,228);
            header(212);
            bevel(70,24,72,19,'a','a','e');
            if (blend) for (int x:new int[]{15,173}) {
                bevel(x,24,24,19,'a','b','d');
                fill(x+2,26,2,15,x==15?'8':'m');
                fill(x+20,26,2,15,x==15?'6':'k');
            }
            bevel(9,46,194,46,'a','b','e');
            fill(75,48,1,42,'a'); fill(76,48,1,42,'d');
            fill(135,48,1,42,'a'); fill(136,48,1,42,'d');
            for(int x:(blend?new int[]{19,55,141,177}:new int[]{37,159})) {
                bevel(x-3,58,22,22,x==55 || !blend && x==37?'n':'8','5','3');
                bevel(x-2,59,20,20,'6','5','4');
                slot(x,61,'a','d','f');
            }
            bevel(79,65,47,8,'a','c','e');
            for(int i=0;i<=4;i++) {
                int x=81+42*i/4;
                fill(x,i%2==0?60:62,1,i%2==0?4:2,'g');
            }
            for(int i=0;i<5;i++) fill(128+i,64+i,1,10-2*i,blend?'8':'m');
            bevel(10,93,95,12,'a','b','d'); bevel(107,93,95,12,'a','b','d');
            bevel(105,106,38,19,'a','b','d');
            for(int i=0;i<15;i++) fill(109+2*i,120,1,3,'c');
            bevel(5,128,202,96,'g','f','d');
            bevel(8,131,196,91,'h','f','e');
            for(int x:new int[]{15,196}) {
                screw(x,136); screw(x,215);
                bevel(x-4,145,9,58,'e','d','h');
                for(int i=0;i<9;i++) {
                    fill(x-2,148+6*i,5,3,'c'); fill(x-2,151+6*i,5,1,'f');
                }
            }
            for(int i=0;i<36;i++) slot(26+18*(i%9),i<27?146+18*(i/9):204,'c','e','h');
            fill(25,200,162,1,'e'); fill(25,201,162,1,'h');
            for(int x=172;x<=182;x+=4) draw(x,134,".2..","22..","2..2","..22",".22.",".2..");
            texture("gui/"+(blend?"blender":"purifier"));
        }
        // Buttons share a single sheet. Corners are separate so their stroke width never scales.
        String[] states={"dcba","ghfd","9874","HGF4","onmk","zyxx","dcba","nlkj","feda"};
        blank(160,20*states.length);
        for(int i=0;i<states.length;i++) {
            int y=i*20;
            char[] s=states[i].toCharArray();
            fill(0,y,160,19,'0');
            bevel(1,y+1,158,17,s[0],s[2],s[3]);
            fill(2,y+2,156,4,s[1]); fill(2,y+2,1,14,s[1]);
            fill(2,y+15,156,2,s[3]);
            pixel(1,y+1,s[1]); pixel(158,y+1,s[3]);
            pixel(2,y+2,s[0]); pixel(3,y+2,s[0]);
            pixel(156,y+2,s[0]); pixel(157,y+2,s[0]);
            if (i>=6) {
                fill(1,y+1,158,17,i==6?'b':i==7?'j':'c');
                fill(1,y+1,158,1,i==6?'c':i==7?'m':'e');
                if(i==7) fill(1,y+1,3,17,'n');
            }
        }
        texture("gui/keys");
    }

    static void tiles() throws Exception {
        // Each material strip uses the whole 16x16 tile. Side slices are selected by the model.
        blank(16,16);
        for(int repeat=0;repeat<4;repeat++) {
            draw(0,4*repeat,
                "hggggggggggggggf",
                "gd566565676655dc",
                "fd455444454554ca",
                "dc333333333333ba");
        }
        texture("block/foot");
        for(String key:List.of("brass","copper","iron","patina")) {
            String ramp=switch(key) {
                case "brass" -> "3456789";
                case "copper" -> "ABCDEFG";
                case "iron" -> "abcdefg";
                default -> "ijklmno";
            };
            char[] p=ramp.toCharArray();
            bevel(0,0,16,16,p[6],p[3],p[0]);
            bevel(1,1,14,14,p[5],p[3],p[1]);
            for(int j=2;j<14;j++)
                for(int i=2;i<14;i++) {
                    int phase=(i+j/3)%10;
                    pixel(i,j,p[phase==4?5:phase==3||phase==5?4:phase>=8?2:3]);
                }
            for(int i:new int[]{2,12}) for(int j:new int[]{2,12})
                bevel(i,j,2,2,p[5],p[3],p[1]);
            texture("block/"+key);
        }
        draw(0,0,
            "bbbbbbbbbbbbbbbb",
            "bffgfggfgfgfffgb",
            "bg9cccccddccc9eb",
            "bfcdeedddddeeceb",
            "bgceed2332deeceb",
            "bgced366663deceb",
            "bfcd26caac62dceb",
            "bfcd36baab63dceb",
            "bgcd36baab63dceb",
            "bgcd26caac62dceb",
            "bgced366663deceb",
            "bgceed2332deeceb",
            "bfcdeedddddeeceb",
            "bg9cccccddccc9eb",
            "bfefeeeeeeeeefeb",
            "baaaaaaaaaaaaaab");
        texture("block/transmission");
        for(int i=0;i<16;i++) {
            draw(0,i,
                i%4==0?"8888888888888886":
                i%4==1?"7656765655565654":
                i%4==2?"6565554544555453":
                       "4433333333333332");
        }
        texture("block/ring");
        draw(0,0,
            "hghgghhghghghhgh",
            "e8feebcdbeefef6c",
            "edeffeddfeeedfdc",
            "cbbbbbbbbbbbbbba",
            "ghhhgggfghhggghf",
            "egefddegeefefgec",
            "edfgefefffddeedc",
            "ccccccccccccccba",
            "ggggghghhggggghg",
            "fdfgffefeffegdfc",
            "ecedededeffefedc",
            "ccbcbcccbcccbbba",
            "fghhhgghhghghggg",
            "efdeegfeeeefeeec",
            "eeedefdeeedeefdc",
            "ccccbbcccccccbaa");
        texture("block/band");
        // Edge of a sight glass, a graduated liquid column, a central pressure gauge,
        // and both magnified blender windows are fitted to whole model faces.
        blank(16,16);
        draw(0,0,
            "4jjjjjjjjjjjjjj4",
            "5lnmmmmmmmnnmml4",
            "5mnllmlklmmllkl4",
            "5mlkkllkklkkjjk4",
            "5nloooonnonnnlk4",
            "5ommnnnnmmmmmll4",
            "5nlmmmmmllllkkk4",
            "5mlmmmmlllklkkk4",
            "5nmllmllllllkjk4",
            "5mlklllkkllkkjk4",
            "5llkkkklkkkkjjj4",
            "5mkklkkkkjkkjji4",
            "5mllkkkkkjkkjji4",
            "5llkkkkkkjkjiji4",
            "5kjjjjjjjjjiiii4",
            "3iiiiiiiiiiiiii3");
        draw(3,4,"..233332..",".37888873.","276hhhh672","37hggghh73",
                 "37hghhyh73","37hghyhg73","36hh1ggg63","2756666572",".24444442.");
        for(int i=0;i<4;i++) fill(13,3+i*3,i%2==0?2:1,1,'g');
        texture("block/refinery");
        for (String key:List.of("amber","aqua")) {
            char[] p=(key.equals("amber")?"BCDFGH":"ijkmno").toCharArray();
            fill(0,0,16,16,'a');
            bevel(1,1,14,14,'7','4','3');
            bevel(2,2,12,12,p[0],p[1],p[2]);
            fill(3,3,10,10,p[1]); fill(4,3,1,10,p[3]);
            int y=key.equals("amber")?6:8;
            fill(3,y,10,13-y,p[2]); fill(3,y,10,1,p[4]);
            fill(4,y+1,8,11-y,p[3]); fill(4,y,1,12-y,p[5]);
            fill(5,3,2,1,p[4]); fill(5,4,1,1,p[4]);
            for(int i=0;i<4;i++) fill(10-i%2,4+i*2,3+i%2,1,'h');
            texture("block/"+key);
        }
        draw(0,0,
            "gggggggggggggggf",
            "gcddddddeddeddcb",
            "gd8cbccccbcbb8db",
            "gdbceehhhheecbdb",
            "gdccehhhhhhoccdb",
            "gdcghhhhgghhgcdb",
            "gdchhhhhhyghhcdb",
            "gechhhchyyghhcdb",
            "gdchhhcycghggcdb",
            "gdchehbbbgghgcdb",
            "gdcgeeeeeeeegcdb",
            "gdcbbfffffffbcdb",
            "gdbccbbbbbbccbdb",
            "gd6cbbccccccb6db",
            "gcdddddddddcccca",
            "baaaaaaaaaaaaaaa");
        texture("block/manometer");
        draw(0,0,
            "3333333333333333",
            "6766565556566556",
            "5433455445454435",
            "4433444333434344",
            "3333333333333333",
            "7666557766665565",
            "6564544455454554",
            "4543434344344444",
            "3333333333333333",
            "6655655666566656",
            "5445545555544455",
            "4434444544454454",
            "3333333333333333",
            "7666655556667665",
            "5544455445545544",
            "3333434433443433");
        // The drawer is flush with the metal frame on all four sides. Cut the hasp into
        // the plank sprite instead of putting a coplanar face over a full-cube model.
        draw(2,0,"877764","866654","645544","633334","875676",
            "75imm4","65mnm4","64iil4","543334","654454","543334","333333");
        texture("block/crate");
        bevel(0,0,16,16,'h','e','c');
        bevel(1,1,14,14,'a','d','f');
        bevel(2,2,12,12,'8','6','4');
        bevel(3,3,10,10,'2','c','7');
        bevel(4,4,8,8,'b','b','d');
        for(int j=5;j<=11;j+=2) fill(5,j,6,1,'a');
        for(int i:new int[]{1,13}) for(int j:new int[]{1,13}) bevel(i,j,2,2,'h','f','b');
        texture("block/intake");

    }

    static final List<String> boxes = new ArrayList<>();
    static final Set<String> materials = new LinkedHashSet<>();
    static final String[] SIDES = {"north","south","west","east","up","down"};
    // Prefix '=' fits an entire 16x16 sprite. Other surfaces use the upper left corner.
    static void box(String name, int x,int y,int z,int w,int h,int d,String front,String side,String top,String bottom) {
        String[] refs = {front,front,side,side,top,bottom};
        var faces = new ArrayList<String>();
        for(int i=0;i<6;i++) {
            String ref=refs[i];
            if(ref==null) continue;
            boolean fit=ref.startsWith("=");
            if(fit) ref=ref.substring(1);
            materials.add(ref);
            int u=fit?16:i==2||i==3?d:w;
            int v=fit?16:i>=4?d:h;
            faces.add("\"%s\":{\"uv\":[0,0,%d,%d],\"texture\":\"#%s\"}".formatted(SIDES[i],u,v,ref));
        }
        boxes.add("{\"name\":\"%s\",\"from\":[%d,%d,%d],\"to\":[%d,%d,%d],\"faces\":{%s}}"
                .formatted(name,x,y,z,x+w,y+h,z+d,String.join(",",faces)));
    }
    static void finish(String key, String particle) throws Exception {
        List<String> tex=new ArrayList<>();
        tex.add("\"particle\": \"#"+particle+"\"");
        for(String s:materials) tex.add("\""+s+"\": \"create_faults:block/"+s+"\"");
        model("block/"+key,"""
            {
              "parent": "minecraft:block/block",
              "textures": {
                %s
              },
              "elements": [
                %s
              ]
            }""".formatted(String.join(",\n    ",tex),String.join(",\n    ",boxes)));
        boxes.clear(); materials.clear();
    }
    static void models() throws Exception {
        for(boolean mix:new boolean[]{true,false}) {
            box("Pedestal",0,1,0,16,4,16,"foot","foot","iron","=transmission");
            box("Foot ring",1,5,1,14,1,14,"brass","brass","brass",null);
            if (mix) {
                for(int x:new int[]{1,10}) {
                    String tank=x==1?"=amber":"=aqua";
                    box("Sight glass",x,6,2,5,6,12,tank,tank,null,null);
                    for(int z:new int[]{3,12})
                        box("Tie rod",x==1?0:15,6,z,1,6,1,"brass","brass","brass","brass");
                    box("Rolled rim",x,12,1,5,2,14,"ring","ring",x==1?"=copper":"=patina","brass");
                }
                box("Spindle",6,6,5,4,6,6,"iron","iron",null,null);
                box("Link",6,12,3,4,2,10,"band","band","iron","iron");
                for(int z:new int[]{3,11})
                    box("Pressure gauge",6,7,z,4,4,2,"=manometer","iron","brass","iron");
            } else {
                box("Filter glass",2,6,2,12,6,12,"=refinery","=refinery",null,null);
                for(int x:new int[]{1,13}) for(int z:new int[]{1,13})
                    box("Corner brace",x,6,z,2,6,2,"copper","copper",null,null);
                box("Rolled copper rim",1,12,1,14,2,14,"copper","copper","=copper",null);
                for(int x:new int[]{2,12}) for(int z:new int[]{2,12})
                    box("Cap screw",x,14,z,2,1,2,"iron","iron","=iron",null);
            }
            box("Bearing",4,14,4,8,1,8,"ring","ring","=transmission",mix?"brass":null);
            finish(mix?"blender":"purifier","iron");
        }
        box("Base",0,0,0,16,2,16,"band","band","iron","=iron");
        box("Drawer",3,2,0,10,12,16,"crate",null,null,null);
        for(int x:new int[]{0,13}) {
            box("Side drawer",x,2,3,3,12,10,null,"crate",null,null);
            for(int z:new int[]{0,13})
                box("Corner iron",x,2,z,3,12,3,"iron","iron",null,null);
        }
        box("Collector",0,14,0,16,2,16,"ring","ring","=intake","iron");
        finish("sorting_depot","crate");
    }

    // Optional proof sheet for inspecting original game assets during development.
    static void preview(Path path) throws Exception {
        var canvas = new BufferedImage(944,756,BufferedImage.TYPE_INT_RGB);
        var g=canvas.createGraphics();
        g.setColor(java.awt.Color.decode("#292733")); g.fillRect(0,0,944,756);
        int i=0;
        for (var e:gallery.entrySet()) if (!e.getKey().startsWith("gui/")) {
            int x=13+(i%10)*93,y=8+(i/10)*90;
            g.drawImage(e.getValue(),x,y,80,80,null);
            i++;
        }
        g.drawImage(gallery.get("gui/assay"),10,288,null);
        g.drawImage(gallery.get("gui/recipes"),312,288,null);
        g.drawImage(gallery.get("gui/recipe_preview"),472,370,null);
        g.drawImage(gallery.get("gui/keys"),630,288,null);
        g.drawImage(gallery.get("gui/blender"),10,518,null);
        g.drawImage(gallery.get("gui/purifier"),232,518,null);
        g.dispose();
        ImageIO.write(canvas,"png",path.toFile());
    }
    public static void main(String... args) throws Exception {
        items(); tiles(); gui(); models();
        if(args.length==1) preview(Path.of(args[0]));
    }
}
