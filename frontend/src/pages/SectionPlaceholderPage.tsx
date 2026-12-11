import { Link } from 'react-router-dom';
import { ArrowLeft } from 'lucide-react';
import { Badge, Button, Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui';

interface SectionPlaceholderPageProps {
  title: string;
  description: string;
  endpointHint: string;
}

export function SectionPlaceholderPage({
  title,
  description,
  endpointHint,
}: SectionPlaceholderPageProps) {
  return (
    <div className="max-w-4xl mx-auto">
      <Card>
        <CardHeader>
          <div>
            <CardTitle>{title}</CardTitle>
            <CardDescription>{description}</CardDescription>
          </div>
          <Badge variant="accent">Next Milestone</Badge>
        </CardHeader>
        <CardContent className="space-y-4">
          <div className="rounded-lg bg-canvas border border-border p-3 font-mono text-xs text-ink-secondary">
            Backend endpoint: <span className="text-ink font-medium">{endpointHint}</span>
          </div>
          <Link to="/app">
            <Button variant="secondary" size="sm" leftIcon={<ArrowLeft className="w-3.5 h-3.5" />}>
              Back to Overview
            </Button>
          </Link>
        </CardContent>
      </Card>
    </div>
  );
}
