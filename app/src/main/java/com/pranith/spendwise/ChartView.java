package com.pranith.spendwise;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Our own donut chart, drawn with Canvas. */
public class ChartView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF circle = new RectF();
    private final List<Double> values = new ArrayList<>();
    private final List<Integer> colors = new ArrayList<>();
    private String centerText = "";

    public ChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public void setData(List<Double> newValues, List<Integer> newColors, String center) {
        values.clear();
        values.addAll(newValues);
        colors.clear();
        colors.addAll(newColors);
        centerText = center;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        float stroke = size * 0.16f;
        float left = (getWidth() - size) / 2 + stroke / 2;
        float top = (getHeight() - size) / 2 + stroke / 2;
        circle.set(left, top, left + size - stroke, top + size - stroke);

        double total = 0;
        for (double value : values) {
            total += value;
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        if (total <= 0) {
            paint.setColor(0xFFE5E1F0);
            canvas.drawArc(circle, 0, 360, false, paint);
        } else {
            float start = -90;
            for (int i = 0; i < values.size(); i++) {
                float sweep = (float) (values.get(i) / total * 360);
                paint.setColor(colors.get(i));
                canvas.drawArc(circle, start, sweep, false, paint);
                start += sweep;
            }
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF2E1065);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setFakeBoldText(true);
        paint.setTextSize(size * 0.11f);
        float baseline = getHeight() / 2f - (paint.descent() + paint.ascent()) / 2;
        canvas.drawText(centerText, getWidth() / 2f, baseline, paint);
        paint.setFakeBoldText(false);
    }
}
