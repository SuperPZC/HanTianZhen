package cn.filmflow.lab;

final class HomeLayout {
    static boolean wide(int widthDp,int heightDp,int smallestDp) {
        return smallestDp>=600 && widthDp>=840 && widthDp>heightDp;
    }
}
