package com.muse.reflex;
import java.util.*;
/** Small common-English list (Monkeytype english core + extras) for OCR validation. */
public class WordList {
    private static final String WORDS =
    "the of to and a in is it you that he was for on are as with his they i at be this have from or one had by word but not what all were we when your can said there use an each which she do how their if will up other about out many then them these so some her would make like him into time has look two more write go see number no way could people my than first water been call who oil its now find long down day did get come made may part over new sound take only little work know place year live me back give most very after thing our just name good sentence man think say great where help through much before line right too mean old any same tell boy follow came want show also around form three small set put end does another well large must big even such because turn here why ask went men read need land different home us move try kind hand picture again change off play spell air away animal house point page letter mother answer found study still learn should world high every near add food between own below country plant last school father keep tree never start city earth eye light thought head under story saw left few while along might close something seem next hard open example begin life always those both paper together got group often run "
    + "govern system program possible general consider course change fact order state nation increase without during however against become through possible public follow interest point system really almost early hold face bring ask lead head hand part place large number group always important until form face learn point large must story begin life always those both paper together got group often run "
    + "about above across act action add afraid again age ago agree air allow almost alone along already also although always among amount answer any appear apple area arm around arrive art ask baby back bad ball band bank base basic bear beat beautiful bed before begin behind believe bell belong below beside best better between big bird black block blood blow blue board boat body bone book bottom box boy branch bread break bright bring broad brother brown build busy but buy by call came camp can capital car care carry case cat catch cause center century certain chair chance change character charge chart check chicken chief child choose circle city claim class clean clear climb clock close cloud coast coat cold collect colony color column come common company compare complete condition consider consonant contain continent continue cook cool copy corn correct cost cotton could count course cover cow create crop cross crowd current cut dance dark day dead deal dear death decide decimal deep degree depend describe desert design determine develop dictionary did die different difficult direct discover discuss distant divide doctor does dog dollar done door double down draw dream dress drink drive drop dry duck during each early earth ease east eat edge effect egg eight either electric element else end enemy energy engine enough enter equal equate especially even evening event every exact example except excite exercise expect experience experiment eye face fact fall family famous farm fast father fear feel feet few field fig fight figure fill final find fine finger finish fire first fish fit five flat floor flow fly follow food foot for force forest form found four fraction free friend front full fun game garden gas gather general gentle get girl give glad glass go gold gone good govern grass great green ground group grow guess gun hair half hand happen happy hard has hat have he head hear heart heat heavy held hello help her here high hill him his history hit hold hole home hope horse hot hour house how huge human hundred hunt hurry ice idea inch include indicate industry insect instrument interest invent iron island it job join joy jump just keep key kill kind king knew know lady lake land language large last late laugh law lay lead learn least leave led left leg length less let letter level lie life lift light like line liquid list listen little live locate log lone long look lost lot loud love low machine made magnet main major make man many map mark market master match material matter may me mean measure meat meet melody member men metal method middle might mile milk million mind mine minute miss mix modern molecule moment money month moon more morning most mother motion mount mountain mouth move much multiply must my name nation natural near necessary neck need neighbor neither never new next night no north nose note nothing notice noun now number numeral object observe occur ocean of off offer office often oh oil old on once one only open operate opposite or order organ original other our out over own oxygen page pair paper paragraph parent park part particular party pass past path pattern pay people per perhaps period person phrase pick picture piece pitch place plain plan plane planet play please plural poem point poor popular port pose position possible pound power practice prepare present press pretty print probable problem process produce product proper property protect prove pull push put quart question quick quiet quite quotient race radio rail rain raise ran range rather reach read ready real reason receive record red region remember repeat reply represent rest result rich ride right ring rise river road rock roll room root rope rose round row rub rule run safe said sail same sand sat save saw say scale school science score sea search season seat second section seed seem segment select self sell send sense sent sentence separate serve set settle seven several shall shape share sharp she sheet shell shine ship shoe shop short should shout show side sight sign silent silver similar simple since sing sister sit six size skill skin sky slave sleep slip slow small smell smile snow so soft soil soldier solution solve some son song soon sound south space speak special speed spell spend spot spread spring square stand star start state station stay steam steel step stick still stone stood stop store story straight strange stream street string strong student study such sudden suffix sugar suggest suit summer sun supply support surface symbol system table tail take talk tall teach team tell temperature ten term test than thank that the their them then there these they thick thin thing think third this those though thought thousand three through throw thus tie time tiny tire to together told tone too tool top total touch toward town track trade train travel tree triangle trip trouble truck true try tube turn two type under unit until up us use usual valley value various verb very view village visit voice vowel wait walk wall want war wash watch water wave way we wear weather week weight well went were west wet wheel when where which while whisper white who whole whose why wide wife wild will win wind window wing winter wire wish with woman wonder wood word work world would write written wrong yard year yellow yes yet you young your "
    + "english monkeytype";
    public static final Set<String> SET = new HashSet<>(Arrays.asList(WORDS.split(" ")));
    /** Returns corrected word, or null if implausible. Splits merged words into two via out list. */
    public static List<String> validate(String raw) {
        String w = raw.toLowerCase().replaceAll("[^a-z]", "");
        List<String> out = new ArrayList<>();
        if (w.isEmpty()) return out;
        if (SET.contains(w)) { out.add(w); return out; }
        // merged words: withd -> with + ? ; try split into two known words
        for (int i = 2; i < w.length() - 1; i++) {
            String a = w.substring(0, i), b = w.substring(i);
            if (SET.contains(a) && SET.contains(b)) { out.add(a); out.add(b); return out; }
        }
        // edit-distance-1 unique correction (common OCR swaps)
        String best = null; int bestCount = 0;
        for (String cand : SET) {
            if (Math.abs(cand.length() - w.length()) > 1) continue;
            if (edit1(w, cand)) { best = cand; bestCount++; if (bestCount > 1) break; }
        }
        if (bestCount == 1) { out.add(best); return out; }
        // impossible patterns: no vowel in long word, triple repeat, etc.
        if (w.length() >= 4 && !w.matches(".*[aeiouy].*")) return out;
        if (w.matches(".*(.)\\1\\1.*")) return out;
        return out; // unknown -> caller re-OCRs / accepts after retries
    }
    private static boolean edit1(String a, String b) {
        int la = a.length(), lb = b.length();
        if (la == lb) {
            int diff = 0, first = -1;
            for (int i = 0; i < la; i++) if (a.charAt(i) != b.charAt(i)) { diff++; if (first < 0) first = i; }
            if (diff == 1) return true;
            // transposition
            return diff == 2 && first + 1 < la && a.charAt(first) == b.charAt(first + 1)
                    && a.charAt(first + 1) == b.charAt(first);
        }
        String s = la < lb ? a : b, l = la < lb ? b : a;
        int i = 0, j = 0, skipped = 0;
        while (i < s.length() && j < l.length()) {
            if (s.charAt(i) == l.charAt(j)) { i++; j++; }
            else { j++; if (++skipped > 1) return false; }
        }
        return true;
    }
}
