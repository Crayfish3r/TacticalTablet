package com.makar.utopia.shop.client;

import com.makar.utopia.shop.TrainingSkill;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;

/** Original 24-unit paths from utopia_training_tree.html. */
enum TrainingIcon {
    RUN, SWIM, VAULT, ROLL, JUMP, DIVE, WALL, CLIMB, HANG, CRAWL, HIDE;

    static TrainingIcon of(TrainingSkill skill) {
        return switch (skill) {
            case FAST_RUN -> RUN;
            case FAST_SWIM -> SWIM;
            case VAULT -> VAULT;
            case BREAKFALL, DODGE -> ROLL;
            case TRICK_JUMP, LONG_JUMP, CASTAWAY, CHARGE_JUMP -> JUMP;
            case DIVE, SKYDIVE -> DIVE;
            case HORIZONTAL_WALL_RUN, WALL_JUMP, SLIDE_DOWN -> WALL;
            case WALL_RUN, CLIMB_UP, POLE_CLIMB -> CLIMB;
            case HANG_ON, HANG_DOWN -> HANG;
            case CRAWL, SLIDE -> CRAWL;
            case HIDE_IN_BLOCK -> HIDE;
        };
    }

    Path2D path() {
        var p = new Path2D.Double();
        switch (this) {
            case RUN -> {
                p.moveTo(13, 4);
                p.append(new Ellipse2D.Double(11.3, 4, 3.4, 3.4), false);
                p.moveTo(4, 11);
                p.lineTo(9, 8);
                p.lineTo(14, 10);
                p.lineTo(18, 12);
                p.moveTo(14, 10);
                p.lineTo(11, 15);
                p.lineTo(16, 17);
                p.lineTo(15, 22);
                p.moveTo(11, 15);
                p.lineTo(6, 20);
                p.lineTo(2, 19);
                p.moveTo(2, 7);
                p.lineTo(7, 7);
                p.moveTo(1, 14);
                p.lineTo(4, 14);
            }
            case SWIM -> {
                p.moveTo(15, 5);
                p.append(new Ellipse2D.Double(13, 5, 4, 4), false);
                p.moveTo(3, 13);
                p.lineTo(9, 9);
                p.lineTo(14, 12);
                p.lineTo(20, 13);
                p.moveTo(2, 17);
                p.quadTo(4, 19, 7, 17);
                p.quadTo(10, 15, 12, 17);
                p.quadTo(14, 19, 17, 17);
                p.quadTo(20, 15, 22, 17);
                p.moveTo(2, 21);
                p.quadTo(4, 23, 7, 21);
                p.quadTo(10, 19, 12, 21);
                p.quadTo(14, 23, 17, 21);
                p.quadTo(20, 19, 22, 21);
            }
            case VAULT -> {
                p.moveTo(3, 21);
                p.lineTo(10, 21);
                p.lineTo(10, 12);
                p.lineTo(21, 12);
                p.lineTo(21, 21);
                p.moveTo(10, 3);
                p.append(new Ellipse2D.Double(8.3, 3, 3.4, 3.4), false);
                p.moveTo(4, 9);
                p.lineTo(9, 7);
                p.lineTo(14, 10);
                p.lineTo(17, 8);
                p.moveTo(9, 7);
                p.lineTo(10, 12);
                p.lineTo(16, 11);
                p.lineTo(20, 16);
            }
            case ROLL -> {
                p.moveTo(4, 20);
                p.lineTo(21, 20);
                p.moveTo(8, 8);
                p.append(new Ellipse2D.Double(6, 8, 4, 4), false);
                p.moveTo(7, 14);
                p.quadTo(6, 20, 14, 19);
                p.lineTo(19, 14);
                p.lineTo(13, 10);
                p.lineTo(10, 15);
                p.moveTo(3, 6);
                p.lineTo(6, 3);
                p.moveTo(3, 6);
                p.lineTo(7, 6);
            }
            case JUMP -> {
                p.moveTo(12, 3);
                p.append(new Ellipse2D.Double(10, 3, 4, 4), false);
                p.moveTo(12, 8);
                p.lineTo(11, 14);
                p.lineTo(16, 17);
                p.lineTo(19, 13);
                p.moveTo(11, 14);
                p.lineTo(5, 18);
                p.moveTo(12, 8);
                p.lineTo(7, 10);
                p.lineTo(3, 6);
                p.moveTo(12, 8);
                p.lineTo(17, 9);
                p.lineTo(20, 5);
                p.moveTo(3, 22);
                p.lineTo(10, 22);
                p.moveTo(20, 22);
                p.lineTo(20, 18);
            }
            case DIVE -> {
                p.moveTo(17, 7);
                p.append(new Ellipse2D.Double(15, 7, 4, 4), false);
                p.moveTo(16, 12);
                p.lineTo(11, 16);
                p.lineTo(5, 14);
                p.lineTo(2, 10);
                p.moveTo(11, 16);
                p.lineTo(13, 21);
                p.moveTo(16, 12);
                p.lineTo(21, 15);
                p.moveTo(3, 4);
                p.lineTo(10, 4);
                p.lineTo(10, 8);
            }
            case WALL -> {
                p.moveTo(20, 2);
                p.lineTo(20, 22);
                p.moveTo(16, 4);
                p.lineTo(20, 4);
                p.moveTo(16, 12);
                p.lineTo(20, 12);
                p.moveTo(16, 20);
                p.lineTo(20, 20);
                p.moveTo(10, 4);
                p.append(new Ellipse2D.Double(8, 4, 4, 4), false);
                p.moveTo(10, 9);
                p.lineTo(12, 15);
                p.lineTo(18, 16);
                p.moveTo(12, 15);
                p.lineTo(6, 20);
                p.moveTo(10, 9);
                p.lineTo(17, 12);
                p.moveTo(3, 9);
                p.lineTo(6, 9);
            }
            case CLIMB -> {
                p.moveTo(17, 2);
                p.lineTo(17, 22);
                p.moveTo(21, 2);
                p.lineTo(21, 22);
                p.moveTo(17, 6);
                p.lineTo(21, 6);
                p.moveTo(17, 12);
                p.lineTo(21, 12);
                p.moveTo(17, 18);
                p.lineTo(21, 18);
                p.moveTo(9, 4);
                p.append(new Ellipse2D.Double(7, 4, 4, 4), false);
                p.moveTo(9, 9);
                p.lineTo(11, 15);
                p.lineTo(17, 16);
                p.moveTo(11, 15);
                p.lineTo(6, 20);
                p.moveTo(9, 9);
                p.lineTo(16, 6);
            }
            case HANG -> {
                p.moveTo(2, 3);
                p.lineTo(22, 3);
                p.moveTo(8, 3);
                p.lineTo(8, 8);
                p.lineTo(12, 12);
                p.lineTo(16, 8);
                p.lineTo(16, 3);
                p.moveTo(12, 7);
                p.append(new Ellipse2D.Double(10.3, 7, 3.4, 3.4), false);
                p.moveTo(12, 12);
                p.lineTo(12, 17);
                p.lineTo(9, 22);
                p.moveTo(12, 17);
                p.lineTo(16, 22);
            }
            case CRAWL -> {
                p.moveTo(2, 20);
                p.lineTo(22, 20);
                p.moveTo(18, 10);
                p.append(new Ellipse2D.Double(16, 10, 4, 4), false);
                p.moveTo(16, 15);
                p.lineTo(9, 13);
                p.lineTo(5, 18);
                p.lineTo(2, 18);
                p.moveTo(16, 15);
                p.lineTo(19, 18);
                p.lineTo(22, 18);
                p.moveTo(9, 13);
                p.lineTo(3, 12);
            }
            case HIDE -> {
                p.moveTo(3, 4);
                p.lineTo(21, 4);
                p.lineTo(21, 20);
                p.lineTo(3, 20);
                p.closePath();
                p.moveTo(6, 7);
                p.lineTo(9, 10);
                p.lineTo(6, 13);
                p.moveTo(18, 7);
                p.lineTo(15, 10);
                p.lineTo(18, 13);
                p.moveTo(6, 17);
                p.lineTo(10, 14);
                p.moveTo(18, 17);
                p.lineTo(14, 14);
                p.moveTo(12, 7);
                p.lineTo(12, 10);
            }
        }
        return p;
    }
}
